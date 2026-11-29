package dev.pschmitt.syncwich.data.settings

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.syncwichDataStore by preferencesDataStore(name = "syncwich_prefs")

/** The user's Mealie connection. Both fields must be non-blank for the app to be usable. */
enum class MealieAuthMethod(val storageValue: String) {
    ApiToken("api_token"),
    Oidc("oidc");

    companion object {
        fun fromStorage(value: String?): MealieAuthMethod =
            entries.firstOrNull { it.storageValue == value } ?: ApiToken
    }
}

data class MealieCredentials(
    val serverUrl: String,
    val apiToken: String,
    val authMethod: MealieAuthMethod = MealieAuthMethod.ApiToken,
) {
    val isValid: Boolean
        get() = serverUrl.isNotBlank() && apiToken.isNotBlank()
}

/**
 * The server base URL and Mealie bearer token, backed by [EncryptedSharedPreferences] (Android
 * Keystore-tied, hence `allowBackup=false` in the manifest - a restored backup couldn't decrypt
 * these anyway). [MealieAuthMethod] distinguishes long-lived API tokens from short-lived OIDC JWTs
 * so the latter can be refreshed before background sync. Read reactively by
 * [dev.pschmitt.syncwich.data.api.DynamicBaseUrlInterceptor] and
 * [dev.pschmitt.syncwich.data.api.AuthInterceptor] at request time, so changing the connection
 * never requires rebuilding the Retrofit/OkHttp stack.
 *
 * Plain, non-secret bookkeeping (last sync timestamp/error) lives in DataStore Preferences
 * instead - see AGENTS.md's architecture section for why credentials and prefs are split this way.
 */
// AndroidX Security Crypto currently deprecates this API without providing a replacement for the
// same encrypted SharedPreferences migration path. Keep it until the library offers one; the
// suppression makes this intentional compatibility boundary visible to the compiler.
@Suppress("DEPRECATION")
@Singleton
class SettingsRepository @Inject constructor(@ApplicationContext private val context: Context) :
    NavigationBarPreferences {

    private val prefs =
        EncryptedSharedPreferences.create(
            context,
            "syncwich_secure_prefs",
            MasterKey.Builder(context).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build(),
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
        )

    private val _credentials = MutableStateFlow(loadCredentials())
    val credentials: StateFlow<MealieCredentials> = _credentials.asStateFlow()

    private val _crashReportingEnabled =
        MutableStateFlow(prefs.getBoolean(KEY_CRASH_REPORTING_ENABLED, true))
    val crashReportingEnabled: StateFlow<Boolean> = _crashReportingEnabled.asStateFlow()

    fun setCrashReportingEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_CRASH_REPORTING_ENABLED, enabled).apply()
        _crashReportingEnabled.value = enabled
    }

    /** True once both a server URL and API token are stored. */
    val isConfigured: Boolean
        get() = _credentials.value.isValid

    /** Epoch millis of the last successful background/foreground sync, or null if never synced. */
    val lastSyncAt: Flow<Long?> = context.syncwichDataStore.data.map { it[KEY_LAST_SYNC_AT] }

    /**
     * Human-readable message from the most recent failed sync, or null if the last one succeeded.
     */
    val lastSyncError: Flow<String?> =
        context.syncwichDataStore.data.map { it[KEY_LAST_SYNC_ERROR] }

    /** Preferences used for background work; manual refreshes remain unrestricted. */
    val syncPreferences: Flow<SyncPreferences> =
        context.syncwichDataStore.data.map { prefs ->
            SyncPreferences(
                syncOnlyOnWifi = prefs[KEY_SYNC_ONLY_ON_WIFI] ?: false,
                syncWhileRoaming = prefs[KEY_SYNC_WHILE_ROAMING] ?: true,
                syncIntervalHours =
                    sanitizeSyncIntervalHours(
                        prefs[KEY_SYNC_INTERVAL_HOURS] ?: DEFAULT_SYNC_INTERVAL_HOURS
                    ),
            )
        }

    val syncOnlyOnWifi: Flow<Boolean> = syncPreferences.map { it.syncOnlyOnWifi }
    val syncWhileRoaming: Flow<Boolean> = syncPreferences.map { it.syncWhileRoaming }
    val syncIntervalHours: Flow<Int> = syncPreferences.map { it.syncIntervalHours }

    /** Whether a new app process should enqueue an immediate background sync. */
    val syncOnAppStart: Flow<Boolean> =
        context.syncwichDataStore.data.map {
            it[KEY_SYNC_ON_APP_START] ?: DEFAULT_SYNC_ON_APP_START
        }

    /** The user's preferred order, with unknown or missing keys resolved by the caller. */
    override val navigationBarOrder: Flow<List<String>> =
        context.syncwichDataStore.data.map { navigationBarOrderFromString(it[KEY_NAV_BAR_ORDER]) }

    /** Destination keys hidden from the bottom navigation bar. */
    override val navigationBarHiddenItems: Flow<Set<String>> =
        context.syncwichDataStore.data.map {
            navigationBarOrderFromString(it[KEY_NAV_BAR_HIDDEN_ITEMS]).toSet()
        }

    /** The user's preferred app text scale, defaulting to the current Material typography size. */
    val fontScale: Flow<Float> =
        context.syncwichDataStore.data.map {
            sanitizeFontScale(it[KEY_FONT_SCALE] ?: DEFAULT_FONT_SCALE)
        }

    val themeMode: Flow<ThemeMode> =
        context.syncwichDataStore.data.map { ThemeMode.fromStorage(it[KEY_THEME_MODE]) }

    val ingredientChecklistEnabled: Flow<Boolean> =
        context.syncwichDataStore.data.map { it[KEY_INGREDIENT_CHECKLIST] ?: false }

    /** Whether the local developer easter egg has been enabled. */
    val developerMode: Flow<Boolean> =
        context.syncwichDataStore.data.map { it[KEY_DEVELOPER_MODE] ?: false }

    val scheduledBackupEnabled: Flow<Boolean> =
        context.syncwichDataStore.data.map { it[KEY_BACKUP_ENABLED] ?: false }

    val scheduledBackupFrequency: Flow<BackupFrequency> =
        context.syncwichDataStore.data.map { BackupFrequency.fromStorage(it[KEY_BACKUP_FREQUENCY]) }

    val scheduledBackupFolderUri: Flow<String?> =
        context.syncwichDataStore.data.map { it[KEY_BACKUP_FOLDER_URI] }

    val lastBackupAt: Flow<Long?> = context.syncwichDataStore.data.map { it[KEY_LAST_BACKUP_AT] }

    val lastBackupError: Flow<String?> =
        context.syncwichDataStore.data.map { it[KEY_LAST_BACKUP_ERROR] }

    /** Whether newly created ad-hoc and scheduled backups include the offline cache and images. */
    val backupIncludeCache: Flow<Boolean> =
        context.syncwichDataStore.data.map { it[KEY_BACKUP_INCLUDE_CACHE] ?: false }

    private val _scheduledBackupPasswordSet =
        MutableStateFlow(loadScheduledBackupPassword().isNotEmpty())
    val scheduledBackupPasswordSet: StateFlow<Boolean> = _scheduledBackupPasswordSet.asStateFlow()

    /** Destination keys explicitly shown by the user, even when their cache is empty. */
    override val navigationBarShownItems: Flow<Set<String>> =
        context.syncwichDataStore.data.map {
            navigationBarOrderFromString(it[KEY_NAV_BAR_SHOWN_ITEMS]).toSet()
        }

    /** True after the first complete foreground sync has populated the offline cache. */
    val initialSyncCompleted: Flow<Boolean> =
        context.syncwichDataStore.data.map { it[KEY_INITIAL_SYNC_COMPLETED] ?: false }

    /** Persists a validated connection. Callers should confirm it works before calling this. */
    fun save(serverUrl: String, apiToken: String) {
        save(serverUrl, apiToken, MealieAuthMethod.ApiToken)
    }

    fun saveOidc(serverUrl: String, apiToken: String) {
        save(serverUrl, apiToken, MealieAuthMethod.Oidc)
    }

    private fun save(serverUrl: String, apiToken: String, authMethod: MealieAuthMethod) {
        val normalizedUrl = serverUrl.trim().trimEnd('/')
        val trimmedToken = apiToken.trim()
        prefs
            .edit()
            .putString(KEY_SERVER_URL, normalizedUrl)
            .putString(KEY_API_TOKEN, trimmedToken)
            .putString(KEY_AUTH_METHOD, authMethod.storageValue)
            .apply()
        _credentials.value = MealieCredentials(normalizedUrl, trimmedToken, authMethod)
    }

    /**
     * Wipes the stored server URL and API token. Does not touch the Room cache - see
     * [dev.pschmitt.syncwich.data.repository.AccountRepository.signOut] for the full sign-out.
     */
    fun clear() {
        prefs.edit().clear().apply()
        _credentials.value = MealieCredentials("", "")
    }

    suspend fun recordSyncSuccess() {
        context.syncwichDataStore.edit { prefs ->
            prefs[KEY_LAST_SYNC_AT] = System.currentTimeMillis()
            prefs.remove(KEY_LAST_SYNC_ERROR)
        }
    }

    suspend fun recordSyncFailure(message: String) {
        context.syncwichDataStore.edit { prefs ->
            prefs[KEY_LAST_SYNC_ERROR] = message.take(MAX_SYNC_ERROR_LENGTH)
        }
    }

    suspend fun setSyncOnlyOnWifi(enabled: Boolean) {
        context.syncwichDataStore.edit { prefs -> prefs[KEY_SYNC_ONLY_ON_WIFI] = enabled }
    }

    suspend fun setSyncWhileRoaming(enabled: Boolean) {
        context.syncwichDataStore.edit { prefs -> prefs[KEY_SYNC_WHILE_ROAMING] = enabled }
    }

    suspend fun setSyncIntervalHours(hours: Int) {
        context.syncwichDataStore.edit { prefs ->
            prefs[KEY_SYNC_INTERVAL_HOURS] = sanitizeSyncIntervalHours(hours)
        }
    }

    suspend fun setSyncOnAppStart(enabled: Boolean) {
        context.syncwichDataStore.edit { prefs -> prefs[KEY_SYNC_ON_APP_START] = enabled }
    }

    suspend fun saveNavigationBarOrder(order: List<String>) {
        context.syncwichDataStore.edit { prefs ->
            prefs[KEY_NAV_BAR_ORDER] = navigationBarOrderToString(order)
        }
    }

    suspend fun setNavigationBarItemHidden(key: String, hidden: Boolean) {
        context.syncwichDataStore.edit { prefs ->
            val current =
                navigationBarOrderFromString(prefs[KEY_NAV_BAR_HIDDEN_ITEMS]).toMutableSet()
            val explicitlyShown =
                navigationBarOrderFromString(prefs[KEY_NAV_BAR_SHOWN_ITEMS]).toMutableSet()
            if (hidden) {
                current += key
                explicitlyShown -= key
            } else {
                current -= key
                explicitlyShown += key
            }
            prefs[KEY_NAV_BAR_HIDDEN_ITEMS] = navigationBarOrderToString(current.toList())
            prefs[KEY_NAV_BAR_SHOWN_ITEMS] = navigationBarOrderToString(explicitlyShown.toList())
        }
    }

    suspend fun saveFontScale(scale: Float) {
        context.syncwichDataStore.edit { prefs -> prefs[KEY_FONT_SCALE] = sanitizeFontScale(scale) }
    }

    suspend fun saveThemeMode(mode: ThemeMode) {
        context.syncwichDataStore.edit { prefs -> prefs[KEY_THEME_MODE] = mode.storageValue }
    }

    suspend fun setIngredientChecklistEnabled(enabled: Boolean) {
        context.syncwichDataStore.edit { prefs -> prefs[KEY_INGREDIENT_CHECKLIST] = enabled }
    }

    suspend fun setDeveloperMode(enabled: Boolean) {
        context.syncwichDataStore.edit { prefs -> prefs[KEY_DEVELOPER_MODE] = enabled }
    }

    suspend fun setScheduledBackupEnabled(enabled: Boolean) {
        context.syncwichDataStore.edit { prefs -> prefs[KEY_BACKUP_ENABLED] = enabled }
    }

    suspend fun setScheduledBackupFrequency(frequency: BackupFrequency) {
        context.syncwichDataStore.edit { prefs ->
            prefs[KEY_BACKUP_FREQUENCY] = frequency.storageValue
        }
    }

    suspend fun setScheduledBackupFolderUri(uri: String?) {
        context.syncwichDataStore.edit { prefs ->
            if (uri.isNullOrBlank()) prefs.remove(KEY_BACKUP_FOLDER_URI)
            else prefs[KEY_BACKUP_FOLDER_URI] = uri
        }
    }

    suspend fun setBackupIncludeCache(enabled: Boolean) {
        context.syncwichDataStore.edit { prefs -> prefs[KEY_BACKUP_INCLUDE_CACHE] = enabled }
    }

    fun scheduledBackupPassword(): String? =
        loadScheduledBackupPassword().takeIf(String::isNotEmpty)

    fun setScheduledBackupPassword(password: String?) {
        if (password.isNullOrEmpty()) prefs.edit().remove(KEY_BACKUP_PASSWORD).apply()
        else prefs.edit().putString(KEY_BACKUP_PASSWORD, password).apply()
        _scheduledBackupPasswordSet.value = !password.isNullOrEmpty()
    }

    suspend fun recordBackupSuccess() {
        context.syncwichDataStore.edit { prefs ->
            prefs[KEY_LAST_BACKUP_AT] = System.currentTimeMillis()
            prefs.remove(KEY_LAST_BACKUP_ERROR)
        }
    }

    suspend fun recordBackupFailure(message: String) {
        context.syncwichDataStore.edit { prefs ->
            prefs[KEY_LAST_BACKUP_ERROR] = message.take(MAX_BACKUP_ERROR_LENGTH)
        }
    }

    suspend fun exportBackupSettings(
        navigationBarCacheState: NavigationBarCacheState? = null
    ): SettingsBackupSnapshot {
        val dataStorePreferences = context.syncwichDataStore.data.first()
        val navigationBarOrder =
            navigationBarOrderFromString(dataStorePreferences[KEY_NAV_BAR_ORDER])
        val navigationBarHiddenItems =
            navigationBarOrderFromString(dataStorePreferences[KEY_NAV_BAR_HIDDEN_ITEMS]).toSet()
        val navigationBarShownItems =
            navigationBarOrderFromString(dataStorePreferences[KEY_NAV_BAR_SHOWN_ITEMS]).toSet()
        val navigationBarVisibleItems =
            navigationBarCacheState
                ?.let { cache ->
                    resolveNavBarOrder(
                            natural = NavigationBarItemKeys.all,
                            persisted = navigationBarOrder,
                            hidden = navigationBarHiddenItems,
                            pinned = setOf(NavigationBarItemKeys.RECIPES),
                            defaultHidden = cache.defaultHiddenItems(),
                            explicitlyShown = navigationBarShownItems,
                        )
                        .toSet()
                }
                .orEmpty()
        return SettingsBackupSnapshot(
            settingsVersion = SETTINGS_BACKUP_VERSION,
            preferences = dataStorePreferences.toBackupPreferences(),
            securePreferences = prefs.all.toBackupPreferences(),
            navigationBarOrder = navigationBarOrder,
            navigationBarHiddenItems = navigationBarHiddenItems,
            navigationBarShownItems = navigationBarShownItems,
            navigationBarVisibleItems = navigationBarVisibleItems,
        )
    }

    suspend fun restoreBackupSettings(snapshot: SettingsBackupSnapshot) {
        if (snapshot.settingsVersion >= SETTINGS_BACKUP_VERSION) {
            context.syncwichDataStore.edit { dataStorePreferences ->
                dataStorePreferences.clear()
                snapshot.preferences.restoreInto(dataStorePreferences)
                if (snapshot.navigationBarVisibleItems.isNotEmpty()) {
                    val restored = snapshot.restoredNavigationBarVisibility()
                    dataStorePreferences[KEY_NAV_BAR_HIDDEN_ITEMS] =
                        navigationBarOrderToString(restored.hiddenItems.toList())
                    dataStorePreferences[KEY_NAV_BAR_SHOWN_ITEMS] =
                        navigationBarOrderToString(restored.shownItems.toList())
                }
            }
            val secureEditor = prefs.edit().clear()
            snapshot.securePreferences.restoreInto(secureEditor)
            secureEditor.apply()
            _credentials.value = loadCredentials()
            _scheduledBackupPasswordSet.value = loadScheduledBackupPassword().isNotEmpty()
            return
        }

        val restoredNavigationBarVisibility = snapshot.restoredNavigationBarVisibility()
        context.syncwichDataStore.edit { prefs ->
            prefs[KEY_NAV_BAR_ORDER] = navigationBarOrderToString(snapshot.navigationBarOrder)
            prefs[KEY_NAV_BAR_HIDDEN_ITEMS] =
                navigationBarOrderToString(restoredNavigationBarVisibility.hiddenItems.toList())
            prefs[KEY_NAV_BAR_SHOWN_ITEMS] =
                navigationBarOrderToString(restoredNavigationBarVisibility.shownItems.toList())
            prefs[KEY_FONT_SCALE] = sanitizeFontScale(snapshot.fontScale)
            snapshot.themeMode?.let { prefs[KEY_THEME_MODE] = it } ?: prefs.remove(KEY_THEME_MODE)
            prefs[KEY_INGREDIENT_CHECKLIST] = snapshot.ingredientChecklistEnabled
            prefs[KEY_DEVELOPER_MODE] = snapshot.developerMode
            prefs[KEY_INITIAL_SYNC_COMPLETED] = snapshot.initialSyncCompleted
            snapshot.lastSyncAt?.let { prefs[KEY_LAST_SYNC_AT] = it }
                ?: prefs.remove(KEY_LAST_SYNC_AT)
            snapshot.lastSyncError?.let { prefs[KEY_LAST_SYNC_ERROR] = it }
                ?: prefs.remove(KEY_LAST_SYNC_ERROR)
            prefs[KEY_SYNC_ONLY_ON_WIFI] = snapshot.syncOnlyOnWifi
            prefs[KEY_SYNC_WHILE_ROAMING] = snapshot.syncWhileRoaming
            prefs[KEY_SYNC_INTERVAL_HOURS] = sanitizeSyncIntervalHours(snapshot.syncIntervalHours)
            prefs[KEY_SYNC_ON_APP_START] = snapshot.syncOnAppStart
            prefs[KEY_BACKUP_ENABLED] = snapshot.scheduledBackupEnabled
            prefs[KEY_BACKUP_FREQUENCY] =
                BackupFrequency.fromStorage(snapshot.scheduledBackupFrequency).storageValue
            snapshot.scheduledBackupFolderUri?.let { prefs[KEY_BACKUP_FOLDER_URI] = it }
                ?: prefs.remove(KEY_BACKUP_FOLDER_URI)
            snapshot.lastBackupAt?.let { prefs[KEY_LAST_BACKUP_AT] = it }
                ?: prefs.remove(KEY_LAST_BACKUP_AT)
            snapshot.lastBackupError?.let { prefs[KEY_LAST_BACKUP_ERROR] = it }
                ?: prefs.remove(KEY_LAST_BACKUP_ERROR)
        }
        setScheduledBackupPassword(snapshot.scheduledBackupPassword)
    }

    /** Atomically records the first sync as complete and updates the ordinary sync metadata. */
    suspend fun recordInitialSyncSuccess() {
        context.syncwichDataStore.edit { prefs ->
            prefs[KEY_INITIAL_SYNC_COMPLETED] = true
            prefs[KEY_LAST_SYNC_AT] = System.currentTimeMillis()
            prefs.remove(KEY_LAST_SYNC_ERROR)
        }
    }

    /**
     * Clears sync bookkeeping when [dev.pschmitt.syncwich.data.repository.AccountRepository] signs
     * out.
     */
    suspend fun resetSyncState() {
        context.syncwichDataStore.edit { prefs ->
            prefs.remove(KEY_INITIAL_SYNC_COMPLETED)
            prefs.remove(KEY_LAST_SYNC_AT)
            prefs.remove(KEY_LAST_SYNC_ERROR)
        }
    }

    private fun loadCredentials(): MealieCredentials =
        MealieCredentials(
            serverUrl = prefs.getString(KEY_SERVER_URL, "") ?: "",
            apiToken = prefs.getString(KEY_API_TOKEN, "") ?: "",
            authMethod = MealieAuthMethod.fromStorage(prefs.getString(KEY_AUTH_METHOD, null)),
        )

    private fun loadScheduledBackupPassword(): String =
        prefs.getString(KEY_BACKUP_PASSWORD, "") ?: ""

    private companion object {
        const val KEY_SERVER_URL = "server_url"
        const val KEY_API_TOKEN = "api_token"
        const val KEY_AUTH_METHOD = "auth_method"
        const val MAX_SYNC_ERROR_LENGTH = 500
        const val MAX_BACKUP_ERROR_LENGTH = 500
        val KEY_NAV_BAR_ORDER = stringPreferencesKey("navigation_bar_order")
        val KEY_NAV_BAR_HIDDEN_ITEMS = stringPreferencesKey("navigation_bar_hidden_items")
        val KEY_FONT_SCALE = androidx.datastore.preferences.core.floatPreferencesKey("font_scale")
        val KEY_THEME_MODE = stringPreferencesKey("theme_mode")
        val KEY_INGREDIENT_CHECKLIST = booleanPreferencesKey("ingredient_checklist")
        val KEY_DEVELOPER_MODE = booleanPreferencesKey("developer_mode")
        val KEY_NAV_BAR_SHOWN_ITEMS = stringPreferencesKey("navigation_bar_shown_items")
        val KEY_INITIAL_SYNC_COMPLETED = booleanPreferencesKey("initial_sync_completed")
        val KEY_LAST_SYNC_AT = longPreferencesKey("last_sync_at")
        val KEY_LAST_SYNC_ERROR = stringPreferencesKey("last_sync_error")
        val KEY_SYNC_ONLY_ON_WIFI = booleanPreferencesKey("sync_only_on_wifi")
        val KEY_SYNC_WHILE_ROAMING = booleanPreferencesKey("sync_while_roaming")
        val KEY_SYNC_INTERVAL_HOURS = intPreferencesKey("sync_interval_hours")
        val KEY_SYNC_ON_APP_START = booleanPreferencesKey("sync_on_app_start")
        val KEY_BACKUP_ENABLED = booleanPreferencesKey("scheduled_backup_enabled")
        val KEY_BACKUP_FREQUENCY = stringPreferencesKey("scheduled_backup_frequency")
        val KEY_BACKUP_FOLDER_URI = stringPreferencesKey("scheduled_backup_folder_uri")
        val KEY_LAST_BACKUP_AT = longPreferencesKey("last_backup_at")
        val KEY_LAST_BACKUP_ERROR = stringPreferencesKey("last_backup_error")
        val KEY_BACKUP_INCLUDE_CACHE = booleanPreferencesKey("backup_include_cache")
        const val KEY_BACKUP_PASSWORD = "scheduled_backup_password"
        const val KEY_CRASH_REPORTING_ENABLED = "crash_reporting_enabled"
    }
}
