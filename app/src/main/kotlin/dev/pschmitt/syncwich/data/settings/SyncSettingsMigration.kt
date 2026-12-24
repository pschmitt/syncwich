package dev.pschmitt.syncwich.data.settings

import androidx.datastore.core.DataMigration
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey

internal val KEY_USE_MOBILE_DATA = booleanPreferencesKey("sync_use_mobile_data")
internal val KEY_KEEP_PHOTOS = booleanPreferencesKey("sync_keep_photos")

private val KEY_ONLY_ON_WIFI = booleanPreferencesKey("sync_only_on_wifi")

/** Settings that are fixed since SW-151, plus the one folded into [KEY_USE_MOBILE_DATA]. */
private val RETIRED_KEYS: List<Preferences.Key<*>> =
    listOf(
        KEY_ONLY_ON_WIFI,
        booleanPreferencesKey("sync_while_roaming"),
        intPreferencesKey("sync_interval_hours"),
        booleanPreferencesKey("sync_on_app_start"),
    )

/**
 * Turns "Sync only on Wi-Fi" into "Use mobile data" and forgets the other old switches (SW-151).
 * Also applied to restored backups, which may hold the old keys.
 */
internal fun migrateSyncSettings(preferences: MutablePreferences) {
    val onlyOnWifi = preferences[KEY_ONLY_ON_WIFI]
    if (onlyOnWifi != null && KEY_USE_MOBILE_DATA !in preferences) {
        preferences[KEY_USE_MOBILE_DATA] = !onlyOnWifi
    }
    RETIRED_KEYS.forEach { preferences.remove(it) }
}

/** Runs [migrateSyncSettings] before the first read after an update. */
internal object SyncSettingsMigration : DataMigration<Preferences> {
    override suspend fun shouldMigrate(currentData: Preferences): Boolean = RETIRED_KEYS.any {
        it in currentData
    }

    override suspend fun migrate(currentData: Preferences): Preferences =
        currentData.toMutablePreferences().also(::migrateSyncSettings).toPreferences()

    override suspend fun cleanUp() = Unit
}

internal fun Preferences.toSyncPreferences(): SyncPreferences {
    val defaults = SyncPreferences()
    return SyncPreferences(
        useMobileData = this[KEY_USE_MOBILE_DATA] ?: defaults.useMobileData,
        keepPhotos = this[KEY_KEEP_PHOTOS] ?: defaults.keepPhotos,
    )
}
