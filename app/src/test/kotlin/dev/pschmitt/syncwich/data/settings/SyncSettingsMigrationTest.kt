package dev.pschmitt.syncwich.data.settings

import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.mutablePreferencesOf
import androidx.datastore.preferences.core.preferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SyncSettingsMigrationTest {
    private val onlyOnWifi = booleanPreferencesKey("sync_only_on_wifi")
    private val whileRoaming = booleanPreferencesKey("sync_while_roaming")
    private val intervalHours = intPreferencesKey("sync_interval_hours")
    private val onAppStart = booleanPreferencesKey("sync_on_app_start")
    private val theme = stringPreferencesKey("theme_mode")

    @Test
    fun `Wi-Fi only keeps mobile data off`() = runTest {
        val migrated = migrate(preferencesOf(onlyOnWifi to true, whileRoaming to true))

        assertFalse(migrated.toSyncPreferences().useMobileData)
        assertTrue(migrated.toSyncPreferences().keepPhotos)
    }

    @Test
    fun `without Wi-Fi only mobile data stays on`() = runTest {
        val explicit = migrate(preferencesOf(onlyOnWifi to false))
        val untouched = migrate(preferencesOf(whileRoaming to false))

        assertTrue(explicit.toSyncPreferences().useMobileData)
        assertTrue(untouched.toSyncPreferences().useMobileData)
    }

    @Test
    fun `retired settings are removed and others kept`() = runTest {
        val migrated =
            migrate(
                preferencesOf(
                    onlyOnWifi to true,
                    whileRoaming to false,
                    intervalHours to 24,
                    onAppStart to false,
                    theme to "dark",
                )
            )

        assertEquals(setOf<Preferences.Key<*>>(KEY_USE_MOBILE_DATA, theme), migrated.asMap().keys)
        assertFalse(SyncSettingsMigration.shouldMigrate(migrated))
    }

    @Test
    fun `a choice made since then wins over a leftover old one`() = runTest {
        val migrated = migrate(preferencesOf(onlyOnWifi to true, KEY_USE_MOBILE_DATA to true))

        assertTrue(migrated.toSyncPreferences().useMobileData)
    }

    @Test
    fun `restoring an older backup with Wi-Fi only turns mobile data off`() {
        val target = mutablePreferencesOf(KEY_USE_MOBILE_DATA to true)
        val snapshot =
            SettingsBackupSnapshot(
                settingsVersion = SETTINGS_BACKUP_VERSION,
                preferences =
                    preferencesOf(onlyOnWifi to true, intervalHours to 12).toBackupPreferences(),
            )

        snapshot.restorePreferencesInto(target)

        assertEquals(setOf<Preferences.Key<*>>(KEY_USE_MOBILE_DATA), target.asMap().keys)
        assertFalse(target.toSyncPreferences().useMobileData)
    }

    @Test
    fun `a new backup brings back both switches`() {
        val stored = preferencesOf(KEY_USE_MOBILE_DATA to false, KEY_KEEP_PHOTOS to false)
        val target = mutablePreferencesOf()

        SettingsBackupSnapshot(
                settingsVersion = SETTINGS_BACKUP_VERSION,
                preferences = stored.toBackupPreferences(),
            )
            .restorePreferencesInto(target)

        assertEquals(
            SyncPreferences(useMobileData = false, keepPhotos = false),
            target.toSyncPreferences(),
        )
    }

    private suspend fun migrate(old: Preferences): Preferences {
        assertTrue(SyncSettingsMigration.shouldMigrate(old))
        return SyncSettingsMigration.migrate(old)
    }
}
