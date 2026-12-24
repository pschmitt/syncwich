package dev.pschmitt.syncwich.sync

import androidx.work.NetworkType

/**
 * Which network a sync may use. Queued work never runs while roaming, and photos are not covered
 * here: they always wait for an unmetered network, see [PhotoSyncWorker].
 */
object SyncNetworkPolicy {
    /** An explicit refresh may use mobile data even when it is off for everything else. */
    fun requiredNetworkType(useMobileData: Boolean, userRequested: Boolean): NetworkType =
        if (useMobileData || userRequested) NetworkType.NOT_ROAMING else NetworkType.UNMETERED

    /**
     * Whether the network that is there right now may be used. Work queued before "Use mobile data"
     * was turned off, or before an update, still carries its old constraint.
     */
    fun mayUseNetwork(
        useMobileData: Boolean,
        isUnmetered: Boolean,
        userRequested: Boolean,
    ): Boolean = useMobileData || isUnmetered || userRequested
}
