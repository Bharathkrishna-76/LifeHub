package com.example.tripsplit.data

import android.content.Context
import com.example.tripsplit.domain.TripSplitThemePreference
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class AppMode {
    DAILY_EXPENSES,
    TRIPSPLIT
}

class TripSplitPreferences(context: Context) {

    private val prefs = context.applicationContext
        .getSharedPreferences("tripsplit_standalone_prefs", Context.MODE_PRIVATE)

    private val _appMode = MutableStateFlow(readAppMode())
    val appMode: StateFlow<AppMode> = _appMode.asStateFlow()

    private val _themePreference = MutableStateFlow(readTheme())
    val themePreference: StateFlow<TripSplitThemePreference> = _themePreference.asStateFlow()

    private val _activeTripId = MutableStateFlow(prefs.getString(KEY_ACTIVE_TRIP_ID, null))
    val activeTripId: StateFlow<String?> = _activeTripId.asStateFlow()

    private val _favoriteTripIds = MutableStateFlow(readStringSet(KEY_FAVORITE_TRIPS))
    val favoriteTripIds: StateFlow<Set<String>> = _favoriteTripIds.asStateFlow()

    fun setAppMode(mode: AppMode) {
        prefs.edit().putString(KEY_APP_MODE, mode.name).apply()
        _appMode.value = mode
    }

    fun setThemePreference(theme: TripSplitThemePreference) {
        prefs.edit().putString(KEY_THEME, theme.name).apply()
        _themePreference.value = theme
    }

    fun toggleLightDark() {
        val next = if (_themePreference.value == TripSplitThemePreference.DARK) {
            TripSplitThemePreference.LIGHT
        } else {
            TripSplitThemePreference.DARK
        }
        setThemePreference(next)
    }

    fun setActiveTripId(tripId: String?) {
        prefs.edit().putString(KEY_ACTIVE_TRIP_ID, tripId).apply()
        _activeTripId.value = tripId
    }

    fun toggleFavoriteTrip(tripId: String) {
        val current = _favoriteTripIds.value.toMutableSet()
        if (!current.add(tripId)) {
            current.remove(tripId)
        }
        prefs.edit().putStringSet(KEY_FAVORITE_TRIPS, current).apply()
        _favoriteTripIds.value = current.toSet()
    }

    // --- Cloud sync tracking (persisted offline-first queue for TripSplit trips) ---

    @Synchronized
    fun getDirtyTripIds(): Set<String> = readStringSet(KEY_DIRTY_TRIP_IDS)

    @Synchronized
    fun markTripDirty(tripId: String) {
        val dirty = readStringSet(KEY_DIRTY_TRIP_IDS).toMutableSet()
        dirty.add(tripId)
        val deleted = readStringSet(KEY_DELETED_TRIP_IDS).toMutableSet()
        deleted.remove(tripId)
        prefs.edit()
            .putStringSet(KEY_DIRTY_TRIP_IDS, dirty)
            .putStringSet(KEY_DELETED_TRIP_IDS, deleted)
            .commit()
    }

    @Synchronized
    fun clearTripDirty(tripId: String) {
        val dirty = readStringSet(KEY_DIRTY_TRIP_IDS).toMutableSet()
        if (dirty.remove(tripId)) {
            prefs.edit().putStringSet(KEY_DIRTY_TRIP_IDS, dirty).commit()
        }
    }

    @Synchronized
    fun getDeletedTripIds(): Set<String> = readStringSet(KEY_DELETED_TRIP_IDS)

    @Synchronized
    fun markTripDeleted(tripId: String) {
        val deleted = readStringSet(KEY_DELETED_TRIP_IDS).toMutableSet()
        deleted.add(tripId)
        val dirty = readStringSet(KEY_DIRTY_TRIP_IDS).toMutableSet()
        dirty.remove(tripId)
        prefs.edit()
            .putStringSet(KEY_DELETED_TRIP_IDS, deleted)
            .putStringSet(KEY_DIRTY_TRIP_IDS, dirty)
            .commit()
    }

    @Synchronized
    fun clearTripDeleted(tripId: String) {
        val deleted = readStringSet(KEY_DELETED_TRIP_IDS).toMutableSet()
        val synced = readStringSet(KEY_CLOUD_SYNCED_TRIP_IDS).toMutableSet()
        val changed = deleted.remove(tripId) or synced.remove(tripId)
        if (changed) {
            prefs.edit()
                .putStringSet(KEY_DELETED_TRIP_IDS, deleted)
                .putStringSet(KEY_CLOUD_SYNCED_TRIP_IDS, synced)
                .commit()
        }
    }

    @Synchronized
    fun isTripKnownInCloud(tripId: String): Boolean =
        tripId in readStringSet(KEY_CLOUD_SYNCED_TRIP_IDS)

    @Synchronized
    fun markTripKnownInCloud(tripId: String) {
        val synced = readStringSet(KEY_CLOUD_SYNCED_TRIP_IDS).toMutableSet()
        if (synced.add(tripId)) {
            prefs.edit().putStringSet(KEY_CLOUD_SYNCED_TRIP_IDS, synced).commit()
        }
    }

    @Synchronized
    fun clearTripKnownInCloud(tripId: String) {
        val synced = readStringSet(KEY_CLOUD_SYNCED_TRIP_IDS).toMutableSet()
        if (synced.remove(tripId)) {
            prefs.edit().putStringSet(KEY_CLOUD_SYNCED_TRIP_IDS, synced).commit()
        }
    }

    @Synchronized
    fun clearAll() {
        prefs.edit().clear().commit()
        _appMode.value = AppMode.DAILY_EXPENSES
        _activeTripId.value = null
        _favoriteTripIds.value = emptySet()
    }

    private fun readAppMode(): AppMode {
        val raw = prefs.getString(KEY_APP_MODE, AppMode.DAILY_EXPENSES.name)
        return AppMode.entries.firstOrNull { it.name == raw } ?: AppMode.DAILY_EXPENSES
    }

    private fun readTheme(): TripSplitThemePreference {
        val raw = prefs.getString(KEY_THEME, TripSplitThemePreference.LIGHT.name)
        return TripSplitThemePreference.entries.firstOrNull { it.name == raw }
            ?: TripSplitThemePreference.LIGHT
    }

    private fun readStringSet(key: String): Set<String> =
        prefs.getStringSet(key, emptySet())?.toSet() ?: emptySet()

    companion object {
        private const val KEY_APP_MODE = "app_mode"
        private const val KEY_THEME = "tripsplit_theme"
        private const val KEY_ACTIVE_TRIP_ID = "active_trip_id"
        private const val KEY_FAVORITE_TRIPS = "favorite_trip_ids"
        private const val KEY_DIRTY_TRIP_IDS = "dirty_trip_ids"
        private const val KEY_DELETED_TRIP_IDS = "deleted_trip_ids"
        private const val KEY_CLOUD_SYNCED_TRIP_IDS = "cloud_synced_trip_ids"

        @Volatile
        private var INSTANCE: TripSplitPreferences? = null

        fun getInstance(context: Context): TripSplitPreferences {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: TripSplitPreferences(context).also { INSTANCE = it }
            }
        }
    }
}
