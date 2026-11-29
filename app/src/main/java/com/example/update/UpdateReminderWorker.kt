package com.example.update

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.example.MainActivity
import com.example.R
import com.google.firebase.Firebase
import com.google.firebase.remoteconfig.remoteConfig
import com.google.firebase.remoteconfig.remoteConfigSettings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withTimeout
import java.util.concurrent.TimeUnit

/**
 * Periodic background worker that reminds users once every 24 hours whenever a newer
 * verified LifeHub APK release is available, stopping reminders automatically once updated.
 */
class UpdateReminderWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val cacheStore = UpdateCacheStore(applicationContext)
        val (installedVersionCode, installedVersionName) =
            ApkSecurityVerifier.getInstalledVersion(applicationContext)

        val remoteConfig = fetchLatestRemoteConfig(installedVersionCode, installedVersionName)
        if (remoteConfig != null) {
            cacheStore.saveCachedConfig(remoteConfig)
        }

        val effectiveConfig = remoteConfig ?: cacheStore.loadCachedConfig()
        val nowMs = System.currentTimeMillis()
        val lastNotifiedAtMs = cacheStore.loadLastUpdateNotificationAtMs()

        if (effectiveConfig == null || !isUpdateAvailable(effectiveConfig, installedVersionCode)) {
            UpdateReminderScheduler.cancelActiveNotification(applicationContext)
            return Result.success()
        }

        if (!shouldSendReminderNotification(
                config = effectiveConfig,
                installedVersionCode = installedVersionCode,
                lastNotifiedAtMs = lastNotifiedAtMs,
                nowMs = nowMs
            )
        ) {
            return Result.success()
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                applicationContext,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) return Result.success()
        }

        UpdateReminderScheduler.ensureChannel(applicationContext)

        val openIntent = Intent(applicationContext, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(EXTRA_OPEN_UPDATE_CHECK, true)
        }
        val pendingIntent = PendingIntent.getActivity(
            applicationContext,
            NOTIFICATION_ID,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val title = applicationContext.getString(
            R.string.update_notification_title,
            effectiveConfig.latestVersionName
        )
        val body = applicationContext.getString(R.string.update_notification_body)

        val notification = NotificationCompat.Builder(applicationContext, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)
            .build()

        runCatching {
            NotificationManagerCompat.from(applicationContext).notify(NOTIFICATION_ID, notification)
            cacheStore.recordUpdateNotificationSent(nowMs)
        }

        return Result.success()
    }

    private suspend fun fetchLatestRemoteConfig(
        installedVersionCode: Long,
        installedVersionName: String
    ): RemoteUpdateConfig? {
        return try {
            val rc = Firebase.remoteConfig
            val settings = remoteConfigSettings {
                minimumFetchIntervalInSeconds = WORKER_REMOTE_CONFIG_MIN_FETCH_SECONDS
                fetchTimeoutInSeconds = 12L
            }
            rc.setConfigSettingsAsync(settings)
            withTimeout(15_000L) {
                rc.fetchAndActivate().await()
            }
            RemoteUpdateConfig(
                latestVersionCode = rc.getLong(RemoteUpdateKeys.LATEST_VERSION_CODE).coerceAtLeast(1L),
                latestVersionName = rc.getString(RemoteUpdateKeys.LATEST_VERSION_NAME)
                    .trim()
                    .take(32)
                    .ifEmpty { installedVersionName },
                apkDownloadUrl = rc.getString(RemoteUpdateKeys.APK_DOWNLOAD_URL).trim().take(512),
                apkSha256 = rc.getString(RemoteUpdateKeys.APK_SHA256).trim().take(64),
                releaseNotes = rc.getString(RemoteUpdateKeys.RELEASE_NOTES).trim().take(1500),
                updateEnabled = rc.getBoolean(RemoteUpdateKeys.UPDATE_ENABLED),
                minimumVersionCode = rc.getLong(RemoteUpdateKeys.MINIMUM_VERSION_CODE).coerceAtLeast(1L),
                fetchedAtEpochMs = System.currentTimeMillis()
            )
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Exception) {
            null
        }
    }

    companion object {
        const val CHANNEL_ID = "lifehub_app_updates"
        const val WORK_NAME = "lifehub_daily_update_reminder"
        const val NOTIFICATION_ID = 42024
        const val EXTRA_OPEN_UPDATE_CHECK = "com.example.extra.OPEN_UPDATE_CHECK"

        // Remind once every 24 hours (with a small tolerance for WorkManager scheduling jitter)
        const val REMINDER_INTERVAL_HOURS = 24L
        const val NOTIFICATION_MIN_INTERVAL_MS = 23L * 60L * 60L * 1000L + 30L * 60L * 1000L
        private const val WORKER_REMOTE_CONFIG_MIN_FETCH_SECONDS = 12L * 60L * 60L

        internal fun isUpdateAvailable(
            config: RemoteUpdateConfig,
            installedVersionCode: Long
        ): Boolean {
            if (!config.updateEnabled) return false
            if (config.latestVersionCode <= installedVersionCode) return false
            return ApkSecurityVerifier.validateDownloadUrl(config.apkDownloadUrl) is UrlValidationResult.Valid
        }

        internal fun shouldSendReminderNotification(
            config: RemoteUpdateConfig,
            installedVersionCode: Long,
            lastNotifiedAtMs: Long,
            nowMs: Long
        ): Boolean {
            if (!isUpdateAvailable(config, installedVersionCode)) return false
            if (lastNotifiedAtMs > 0L && (nowMs - lastNotifiedAtMs) < NOTIFICATION_MIN_INTERVAL_MS) {
                return false
            }
            return true
        }
    }
}

object UpdateReminderScheduler {

    fun ensureChannel(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        val channel = NotificationChannel(
            UpdateReminderWorker.CHANNEL_ID,
            context.getString(R.string.update_notification_channel_name),
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            description = context.getString(R.string.update_notification_channel_desc)
        }
        manager.createNotificationChannel(channel)
    }

    fun ensureScheduled(context: Context) {
        runCatching {
            val request = PeriodicWorkRequestBuilder<UpdateReminderWorker>(
                UpdateReminderWorker.REMINDER_INTERVAL_HOURS,
                TimeUnit.HOURS
            )
                .setInitialDelay(UpdateReminderWorker.REMINDER_INTERVAL_HOURS, TimeUnit.HOURS)
                .build()

            WorkManager.getInstance(context.applicationContext).enqueueUniquePeriodicWork(
                UpdateReminderWorker.WORK_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                request
            )
        }
    }

    fun scheduleNextIn24Hours(context: Context) {
        runCatching {
            val request = PeriodicWorkRequestBuilder<UpdateReminderWorker>(
                UpdateReminderWorker.REMINDER_INTERVAL_HOURS,
                TimeUnit.HOURS
            )
                .setInitialDelay(UpdateReminderWorker.REMINDER_INTERVAL_HOURS, TimeUnit.HOURS)
                .build()

            WorkManager.getInstance(context.applicationContext).enqueueUniquePeriodicWork(
                UpdateReminderWorker.WORK_NAME,
                ExistingPeriodicWorkPolicy.UPDATE,
                request
            )
        }
    }

    fun cancelActiveNotification(context: Context) {
        runCatching {
            NotificationManagerCompat.from(context.applicationContext)
                .cancel(UpdateReminderWorker.NOTIFICATION_ID)
        }
    }
}
