package dev.pschmitt.syncwich.sync

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import dev.pschmitt.syncwich.data.repository.RecipeTimelineRepository
import dev.pschmitt.syncwich.data.settings.SettingsRepository

/** Sends "I made this" entries recorded offline, without waiting for the next full sync. */
@HiltWorker
class TimelinePushWorker
@AssistedInject
constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val timelineRepository: RecipeTimelineRepository,
    private val settingsRepository: SettingsRepository,
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result =
        if (settingsRepository.isConfigured) {
            timelinePushResult(timelineRepository.syncPendingEvents(), runAttemptCount)
        } else {
            Result.success()
        }
}

internal const val MAX_TIMELINE_PUSH_RETRIES = 5

/**
 * The regular sync tries again after the last retry. Giving up is no failure, because that would
 * also cancel a push that waits for this one to end.
 */
internal fun timelinePushResult(
    sent: Result<Unit>,
    runAttemptCount: Int,
): androidx.work.ListenableWorker.Result =
    if (sent.isFailure && runAttemptCount < MAX_TIMELINE_PUSH_RETRIES) {
        androidx.work.ListenableWorker.Result.retry()
    } else {
        androidx.work.ListenableWorker.Result.success()
    }
