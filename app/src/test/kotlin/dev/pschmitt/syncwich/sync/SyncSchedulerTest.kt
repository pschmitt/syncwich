package dev.pschmitt.syncwich.sync

import androidx.work.ExistingWorkPolicy
import androidx.work.WorkInfo
import dev.pschmitt.syncwich.data.settings.SyncPreferences
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SyncSchedulerTest {

    @Test
    fun `automatic startup waits briefly when cached data exists`() {
        assertEquals(SyncScheduler.STARTUP_SYNC_DELAY_MILLIS, startupSyncDelayMillis(true))
    }

    @Test
    fun `automatic startup is immediate when cache is empty`() {
        assertEquals(0L, startupSyncDelayMillis(false))
    }

    @Test
    fun `an immediate sync replaces one that waits for its retry`() {
        assertEquals(
            ExistingWorkPolicy.REPLACE,
            immediateSyncPolicy(listOf(WorkInfo.State.ENQUEUED)),
        )
        assertEquals(ExistingWorkPolicy.REPLACE, immediateSyncPolicy(emptyList()))
    }

    @Test
    fun `an immediate sync never interrupts a running one`() {
        assertEquals(ExistingWorkPolicy.KEEP, immediateSyncPolicy(listOf(WorkInfo.State.RUNNING)))
    }

    @Test
    fun `returning to the app only syncs a cache that went stale`() {
        val now = 10 * SyncScheduler.STALE_ON_RETURN_MILLIS

        assertTrue(isStaleOnReturn(now - SyncScheduler.STALE_ON_RETURN_MILLIS, now))
        assertFalse(isStaleOnReturn(now - 1_000, now))
        assertFalse(isStaleOnReturn(null, now))
    }

    @Test
    fun `only a queued refresh by the user counts as waiting`() {
        fun work(state: WorkInfo.State, userRequested: Boolean) =
            WorkInfo(
                UUID.randomUUID(),
                state,
                syncRequest(SyncPreferences(), userRequested).tags,
            )

        assertTrue(work(WorkInfo.State.ENQUEUED, userRequested = true).isWaitingRefresh())
        assertFalse(work(WorkInfo.State.RUNNING, userRequested = true).isWaitingRefresh())
        assertFalse(work(WorkInfo.State.ENQUEUED, userRequested = false).isWaitingRefresh())
    }

    @Test
    fun `without a network the state is offline, whatever it says about roaming`() {
        assertEquals(NetworkState.OFFLINE, networkState(isOnline = false, isRoaming = true))
        assertEquals(NetworkState.ROAMING, networkState(isOnline = true, isRoaming = true))
        assertEquals(NetworkState.CONNECTED, networkState(isOnline = true, isRoaming = false))
    }
}
