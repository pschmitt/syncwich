package dev.pschmitt.syncwich.ui.home

import dev.pschmitt.syncwich.sync.SyncStatus
import dev.pschmitt.syncwich.sync.SyncStatusState
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class HomeRefreshTest {

    @Test
    fun `automatic startup sync stays in the sync card`() {
        assertFalse(
            isHomePullToRefreshActive(
                SyncStatus(state = SyncStatusState.SYNCING),
                userRefreshRequested = false,
            )
        )
    }

    @Test
    fun `user refresh exposes the pull indicator while syncing`() {
        assertTrue(
            isHomePullToRefreshActive(
                SyncStatus(state = SyncStatusState.SYNCING),
                userRefreshRequested = true,
            )
        )
    }

    @Test
    fun `a user refresh is over when its sync ends`() = runTest {
        val status = MutableStateFlow(SyncStatus(state = SyncStatusState.STALE))
        val refresh = launch { awaitSyncEnd(status) }
        runCurrent()
        status.value = SyncStatus(state = SyncStatusState.SYNCING)
        runCurrent()
        assertTrue(refresh.isActive)

        status.value = SyncStatus(state = SyncStatusState.SYNCED)
        runCurrent()

        assertTrue(refresh.isCompleted)
    }

    @Test
    fun `a user refresh that never starts does not claim a later automatic sync`() = runTest {
        val status = MutableStateFlow(SyncStatus(state = SyncStatusState.STALE))
        val refresh = launch { awaitSyncEnd(status) }

        advanceTimeBy(11_000)

        assertTrue(refresh.isCompleted)
    }
}
