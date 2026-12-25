package dev.pschmitt.syncwich.sync

import android.app.Application
import androidx.work.BackoffPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.ListenableWorker
import androidx.work.NetworkType
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.testing.WorkManagerTestInitHelper
import dev.pschmitt.syncwich.data.settings.SyncPreferences
import java.io.IOException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class TimelinePushTest {

    @Test
    fun `several entries recorded offline leave one push waiting for a network`() = runTest {
        val context = RuntimeEnvironment.getApplication()
        WorkManagerTestInitHelper.initializeTestWorkManager(context)
        val workManager = WorkManager.getInstance(context)

        repeat(3) { workManager.enqueueTimelinePush(SyncPreferences()) }

        val waiting =
            workManager.getWorkInfosForUniqueWork(TimelinePushScheduler.WORK_NAME).get().single()
        assertEquals(WorkInfo.State.ENQUEUED, waiting.state)
    }

    @Test
    fun `it follows the network settings and retries like the shopping list`() {
        for (preferences in
            listOf(SyncPreferences(useMobileData = true), SyncPreferences(useMobileData = false))) {
            val push = timelinePushRequest(preferences).workSpec
            val shopping = shoppingPushRequest(preferences).workSpec

            assertEquals(shopping.constraints, push.constraints)
            assertEquals(30_000L, push.backoffDelayDuration)
            assertEquals(BackoffPolicy.EXPONENTIAL, push.backoffPolicy)
        }
        assertEquals(
            NetworkType.UNMETERED,
            timelinePushRequest(SyncPreferences(useMobileData = false))
                .workSpec
                .constraints
                .requiredNetworkType,
        )
    }

    @Test
    fun `a running push is never cancelled`() {
        assertEquals(
            ExistingWorkPolicy.APPEND_OR_REPLACE,
            timelinePushPolicy(listOf(WorkInfo.State.RUNNING)),
        )
        assertEquals(
            ExistingWorkPolicy.REPLACE,
            timelinePushPolicy(listOf(WorkInfo.State.ENQUEUED)),
        )
        assertEquals(ExistingWorkPolicy.REPLACE, timelinePushPolicy(emptyList()))
    }

    @Test
    fun `it retries a failure for a while and then leaves it to the regular sync`() {
        val failed = Result.failure<Unit>(IOException("offline"))

        assertEquals(ListenableWorker.Result.retry(), timelinePushResult(failed, 0))
        assertEquals(
            ListenableWorker.Result.success(),
            timelinePushResult(failed, MAX_TIMELINE_PUSH_RETRIES),
        )
        assertEquals(
            ListenableWorker.Result.success(),
            timelinePushResult(Result.success(Unit), 0),
        )
    }
}
