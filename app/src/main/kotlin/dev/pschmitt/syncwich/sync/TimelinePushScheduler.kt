package dev.pschmitt.syncwich.sync

import androidx.work.ExistingWorkPolicy
import androidx.work.WorkInfo
import androidx.work.WorkManager
import dev.pschmitt.syncwich.data.db.dao.RecipeTimelineEventDao
import dev.pschmitt.syncwich.data.repository.TimelinePush
import dev.pschmitt.syncwich.data.settings.SettingsRepository
import dev.pschmitt.syncwich.data.settings.SyncPreferences
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** Queues [TimelinePushWorker] for "I made this" entries that Mealie does not have yet. */
@Singleton
class TimelinePushScheduler
@Inject
constructor(
    private val workManager: WorkManager,
    private val timelineEventDao: RecipeTimelineEventDao,
    private val settingsRepository: SettingsRepository,
) : TimelinePush {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun schedule() {
        scope.launch {
            workManager.enqueueTimelinePush(settingsRepository.syncPreferences.first())
        }
    }

    /** For entries whose push got lost, or that an older version left behind. */
    fun scheduleIfWaiting() {
        scope.launch { if (timelineEventDao.getPending().isNotEmpty()) schedule() }
    }

    companion object {
        const val WORK_NAME = "syncwich_timeline_push"
    }
}

internal suspend fun WorkManager.enqueueTimelinePush(preferences: SyncPreferences) {
    val current = getWorkInfosForUniqueWorkFlow(TimelinePushScheduler.WORK_NAME).first()
    enqueueUniqueWork(
        TimelinePushScheduler.WORK_NAME,
        timelinePushPolicy(current.map { it.state }),
        timelinePushRequest(preferences),
    )
}

/**
 * A waiting push is replaced, so a fresh entry is not stuck behind a retry delay. A running one is
 * never cancelled, because its request could still arrive after the check for duplicates; the new
 * push follows it, for an entry that the running one did not see.
 */
internal fun timelinePushPolicy(current: List<WorkInfo.State>): ExistingWorkPolicy =
    if (WorkInfo.State.RUNNING in current) ExistingWorkPolicy.APPEND_OR_REPLACE
    else ExistingWorkPolicy.REPLACE
