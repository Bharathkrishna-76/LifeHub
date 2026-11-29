package com.example

import com.example.update.AppUpdateManager
import com.example.update.RemoteUpdateConfig
import com.example.update.UpdateReminderWorker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateReminderTest {

    private val validConfig = RemoteUpdateConfig(
        latestVersionCode = 10200L,
        latestVersionName = "1.2.0",
        apkDownloadUrl = "https://github.com/Bharathkrishna-76/LifeHub/releases/download/v1.2.0/LifeHub-v1.2.0-release.apk",
        apkSha256 = "",
        releaseNotes = "Bug fixes",
        updateEnabled = true,
        minimumVersionCode = 10000L,
        fetchedAtEpochMs = 1_700_000_000_000L
    )

    @Test
    fun inAppRemindLaterCooldownIs24Hours() {
        assertEquals(24L * 60L * 60L * 1000L, AppUpdateManager.REMIND_LATER_COOLDOWN_MS)
        assertEquals(24L, UpdateReminderWorker.REMINDER_INTERVAL_HOURS)
    }

    @Test
    fun sendsNotificationOncePer24HoursUntilUpdated() {
        val now = 2_000_000_000_000L
        val twelveHoursAgo = now - (12L * 60L * 60L * 1000L)
        val twentyFourHoursAgo = now - (24L * 60L * 60L * 1000L)

        // First reminder when outdated should fire
        assertTrue(
            UpdateReminderWorker.shouldSendReminderNotification(
                config = validConfig,
                installedVersionCode = 10100L,
                lastNotifiedAtMs = 0L,
                nowMs = now
            )
        )

        // Within 24h should NOT fire again
        assertFalse(
            UpdateReminderWorker.shouldSendReminderNotification(
                config = validConfig,
                installedVersionCode = 10100L,
                lastNotifiedAtMs = twelveHoursAgo,
                nowMs = now
            )
        )

        // After 24h while still outdated should fire again
        assertTrue(
            UpdateReminderWorker.shouldSendReminderNotification(
                config = validConfig,
                installedVersionCode = 10100L,
                lastNotifiedAtMs = twentyFourHoursAgo,
                nowMs = now
            )
        )

        // Once updated to latest version, must NOT fire
        assertFalse(
            UpdateReminderWorker.shouldSendReminderNotification(
                config = validConfig,
                installedVersionCode = 10200L,
                lastNotifiedAtMs = 0L,
                nowMs = now
            )
        )

        // Untrusted URL or disabled flag must NOT fire
        assertFalse(
            UpdateReminderWorker.shouldSendReminderNotification(
                config = validConfig.copy(updateEnabled = false),
                installedVersionCode = 10100L,
                lastNotifiedAtMs = 0L,
                nowMs = now
            )
        )
        assertFalse(
            UpdateReminderWorker.shouldSendReminderNotification(
                config = validConfig.copy(apkDownloadUrl = "https://evil.example.com/app.apk"),
                installedVersionCode = 10100L,
                lastNotifiedAtMs = 0L,
                nowMs = now
            )
        )
    }
}
