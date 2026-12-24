package dev.pschmitt.syncwich.data.settings

/** What the user decides about syncing. Everything else about it is fixed. */
data class SyncPreferences(
    /** Text only: photos wait for an unmetered network either way. */
    val useMobileData: Boolean = true,
    /** Download recipe photos ahead, so they show without a connection. */
    val keepPhotos: Boolean = true,
)
