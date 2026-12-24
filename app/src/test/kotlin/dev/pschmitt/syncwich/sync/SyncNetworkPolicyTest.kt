package dev.pschmitt.syncwich.sync

import androidx.work.NetworkType
import dev.pschmitt.syncwich.data.settings.SyncPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SyncNetworkPolicyTest {
    private val mobileDataOn = SyncPreferences(useMobileData = true)
    private val mobileDataOff = SyncPreferences(useMobileData = false)

    @Test
    fun `automatic syncs use mobile data only when allowed and never while roaming`() {
        assertEquals(NetworkType.NOT_ROAMING, automaticSync(mobileDataOn))
        assertEquals(NetworkType.UNMETERED, automaticSync(mobileDataOff))
    }

    @Test
    fun `pulling to refresh may use mobile data even when it is off, but not while roaming`() {
        assertEquals(NetworkType.NOT_ROAMING, pullToRefresh(mobileDataOff))
        assertEquals(NetworkType.NOT_ROAMING, pullToRefresh(mobileDataOn))
    }

    @Test
    fun `photos wait for an unmetered network`() {
        assertEquals(
            NetworkType.UNMETERED,
            photosRequest().workSpec.constraints.requiredNetworkType,
        )
    }

    @Test
    fun `queued shopping changes follow the mobile data setting`() {
        assertEquals(
            NetworkType.UNMETERED,
            shoppingPushRequest(mobileDataOff).workSpec.constraints.requiredNetworkType,
        )
        assertEquals(
            NetworkType.NOT_ROAMING,
            shoppingPushRequest(mobileDataOn).workSpec.constraints.requiredNetworkType,
        )
    }

    @Test
    fun `only the pull is marked as requested by the user`() {
        fun isMarked(userRequested: Boolean) =
            syncRequest(mobileDataOff, userRequested)
                .workSpec
                .input
                .getBoolean(SyncScheduler.KEY_USER_REQUESTED, false)

        assertTrue(isMarked(userRequested = true))
        assertFalse(isMarked(userRequested = false))
    }

    @Test
    fun `work queued with an older constraint stops on mobile data that is off`() {
        assertFalse(mayUse(useMobileData = false, isUnmetered = false, userRequested = false))
        assertTrue(mayUse(useMobileData = false, isUnmetered = true, userRequested = false))
        assertTrue(mayUse(useMobileData = true, isUnmetered = false, userRequested = false))
        assertTrue(mayUse(useMobileData = false, isUnmetered = false, userRequested = true))
    }

    private fun automaticSync(preferences: SyncPreferences) =
        syncRequest(preferences, userRequested = false).workSpec.constraints.requiredNetworkType

    private fun pullToRefresh(preferences: SyncPreferences) =
        syncRequest(preferences, userRequested = true).workSpec.constraints.requiredNetworkType

    private fun mayUse(useMobileData: Boolean, isUnmetered: Boolean, userRequested: Boolean) =
        SyncNetworkPolicy.mayUseNetwork(useMobileData, isUnmetered, userRequested)
}
