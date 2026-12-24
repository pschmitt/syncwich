package dev.pschmitt.syncwich.ui.home

import dev.pschmitt.syncwich.sync.NetworkState
import dev.pschmitt.syncwich.sync.SyncStatus
import dev.pschmitt.syncwich.sync.SyncStatusState
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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

    @Test
    fun `a refresh that waits says why`() {
        assertEquals(
            "Waiting until you're no longer roaming.",
            refreshWaitingMessage(NetworkState.ROAMING, syncError = null),
        )
        assertEquals(
            "You're offline. Waiting for a connection.",
            refreshWaitingMessage(NetworkState.OFFLINE, syncError = "Couldn't reach the server."),
        )
        assertNotNull(refreshWaitingMessage(NetworkState.CONNECTED, syncError = null))
    }

    @Test
    fun `with a connection the error of the last try is shown instead`() {
        assertNull(
            refreshWaitingMessage(NetworkState.CONNECTED, syncError = "Couldn't reach the server.")
        )
    }

    @Test
    fun `the waiting message follows the network and ends when the sync starts`() = runTest {
        val waiting = MutableStateFlow(false)
        val network = MutableStateFlow(NetworkState.OFFLINE)
        val shown = mutableListOf<String?>()
        val job = launch {
            refreshWaitingMessages(waiting, network, MutableStateFlow(null)).toList(shown)
        }
        runCurrent()

        waiting.value = true
        advanceTimeBy(1_500)
        network.value = NetworkState.ROAMING
        runCurrent()
        waiting.value = false
        runCurrent()
        job.cancel()

        assertEquals(
            listOf(
                null,
                "You're offline. Waiting for a connection.",
                "Waiting until you're no longer roaming.",
                null,
            ),
            shown,
        )
    }

    @Test
    fun `a refresh that starts at once shows no waiting message`() = runTest {
        val waiting = MutableStateFlow(true)
        val shown = mutableListOf<String?>()
        val job = launch {
            refreshWaitingMessages(
                    waiting,
                    MutableStateFlow(NetworkState.CONNECTED),
                    MutableStateFlow(null),
                )
                .toList(shown)
        }
        advanceTimeBy(200)
        waiting.value = false
        advanceTimeBy(5_000)
        job.cancel()

        assertEquals(listOf<String?>(null), shown)
    }

    @Test
    fun `an interrupted sync counts as no result but a finished or failed one does`() {
        val before = SyncStatus(state = SyncStatusState.STALE, lastSyncAt = 1)

        assertTrue(endedWithoutResult(before, before))
        assertFalse(endedWithoutResult(before, before.copy(lastSyncAt = 2)))
        assertFalse(endedWithoutResult(before, before.copy(errorMessage = "No answer")))
        assertFalse(endedWithoutResult(before, before.copy(state = SyncStatusState.SYNCING)))
    }
}
