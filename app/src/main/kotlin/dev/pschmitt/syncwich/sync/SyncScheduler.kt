package dev.pschmitt.syncwich.sync

import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.ListenableWorker
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequest
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.workDataOf
import dev.pschmitt.syncwich.data.repository.RecipeRepository
import dev.pschmitt.syncwich.data.repository.UnsentChangesRepository
import dev.pschmitt.syncwich.data.settings.SettingsRepository
import dev.pschmitt.syncwich.data.settings.SyncPreferences
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** Enqueues [SyncWorker] periodically and once at app/onboarding startup. */
@Singleton
class SyncScheduler
@Inject
constructor(
    private val workManager: WorkManager,
    private val recipeRepository: RecipeRepository,
    private val settingsRepository: SettingsRepository,
    private val unsentChangesRepository: UnsentChangesRepository,
) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var startupJob: Job? = null

    fun schedulePeriodic() {
        scope.launch { enqueuePeriodic(settingsRepository.syncPreferences.first()) }
    }

    private fun enqueuePeriodic(preferences: SyncPreferences) {
        val request =
            PeriodicWorkRequestBuilder<SyncWorker>(
                    SYNC_INTERVAL_HOURS,
                    TimeUnit.HOURS,
                )
                .setConstraints(syncConstraints(preferences, userRequested = false))
                .setBackoffCriteria(
                    BackoffPolicy.EXPONENTIAL,
                    BACKOFF_DELAY_MINUTES,
                    TimeUnit.MINUTES,
                )
                .build()
        workManager.enqueueUniquePeriodicWork(
            PERIODIC_WORK_NAME,
            ExistingPeriodicWorkPolicy.UPDATE,
            request,
        )
    }

    /**
     * Queues an immediate one-off sync without making the caller wait for it, after a connection
     * change or a restored backup.
     */
    fun scheduleStartup() {
        startupJob?.cancel()
        startupJob = scope.launch {
            enqueueNow(settingsRepository.syncPreferences.first(), userRequested = false)
        }
    }

    /** Enqueues the automatic process-start pass. */
    fun scheduleAppStart() {
        startupJob?.cancel()
        startupJob = scope.launch {
            val hasCachedData =
                recipeRepository.observeRecipes().first().isNotEmpty() ||
                    settingsRepository.initialSyncCompleted.first()
            delay(startupSyncDelayMillis(hasCachedData))
            workManager.enqueueUniqueWork(
                STARTUP_WORK_NAME,
                ExistingWorkPolicy.KEEP,
                syncRequest(settingsRepository.syncPreferences.first(), userRequested = false),
            )
        }
    }

    /**
     * Refreshes a cache that went stale while the app stayed in memory. The process-start pass does
     * not cover that, because Android can keep the process for days. Does nothing while that pass
     * is still being prepared.
     */
    fun syncIfStale() {
        if (startupJob?.isActive == true) return
        startupJob = scope.launch {
            if (!settingsRepository.isConfigured) return@launch
            if (!isStaleOnReturn(settingsRepository.lastSyncAt.first(), System.currentTimeMillis()))
                return@launch
            enqueueNow(settingsRepository.syncPreferences.first(), userRequested = false)
        }
    }

    /** Starts now, even when an earlier attempt still waits for its retry delay. */
    private suspend fun enqueueNow(preferences: SyncPreferences, userRequested: Boolean) {
        val current = workManager.getWorkInfosForUniqueWorkFlow(STARTUP_WORK_NAME).first()
        // A refresh that waits for its first try may use more networks than an automatic sync, and
        // Home tells the user about it. Do not take it away.
        if (!userRequested && current.any { it.isWaitingRefresh() && it.runAttemptCount == 0 }) {
            return
        }
        workManager.enqueueUniqueWork(
            STARTUP_WORK_NAME,
            immediateSyncPolicy(current.map { it.state }),
            syncRequest(preferences, userRequested),
        )
    }

    /**
     * Sends queued shopping-list changes as soon as the network settings allow it. A new request
     * replaces a waiting or running one, so a fresh change is never stuck behind a retry delay;
     * interrupting a pass is safe because the queue recognizes what already arrived.
     */
    fun sendShoppingChanges() {
        scope.launch {
            workManager.enqueueUniqueWork(
                SHOPPING_PUSH_WORK_NAME,
                ExistingWorkPolicy.REPLACE,
                shoppingPushRequest(settingsRepository.syncPreferences.first()),
            )
        }
    }

    /**
     * Queues the full pass for an explicit refresh. It may use mobile data even when that is off
     * for automatic syncs; photos still wait for Wi-Fi.
     */
    fun syncAll() {
        startupJob?.cancel()
        startupJob = scope.launch {
            enqueueNow(settingsRepository.syncPreferences.first(), userRequested = true)
        }
    }

    /** Pulling a list also sends what waits, of any kind; without that it only reloads the list. */
    fun syncIfUnsent() {
        scope.launch { if (unsentChangesRepository.observe().first().total > 0) syncAll() }
    }

    /**
     * Fetches the photos of what is cached now as soon as there is an unmetered network. Replacing
     * a running pass loses nothing: the new one skips what is already stored.
     */
    fun schedulePhotos() {
        workManager.enqueueUniqueWork(
            PHOTOS_WORK_NAME,
            ExistingWorkPolicy.REPLACE,
            photosRequest(),
        )
    }

    fun cancelPhotos() {
        workManager.cancelUniqueWork(PHOTOS_WORK_NAME)
    }

    /** Removes a queued startup pass when the first sync is being run in the foreground. */
    fun cancelStartup() {
        startupJob?.cancel()
        startupJob = null
        workManager.cancelUniqueWork(STARTUP_WORK_NAME)
    }

    companion object {
        const val PERIODIC_WORK_NAME = "syncwich_periodic_sync"
        const val STARTUP_WORK_NAME = "syncwich_startup_sync"
        const val SHOPPING_PUSH_WORK_NAME = "syncwich_shopping_push"
        const val PHOTOS_WORK_NAME = "syncwich_photos_sync"
        const val KEY_USER_REQUESTED = "user_requested"
        const val TAG_USER_REQUESTED = "syncwich_user_requested"
        const val SYNC_INTERVAL_HOURS = 6L
        const val PUSH_BACKOFF_DELAY_SECONDS = 30L
        const val BACKOFF_DELAY_MINUTES = 15L
        const val STARTUP_SYNC_DELAY_MILLIS = 2_000L
        const val STALE_ON_RETURN_MILLIS = 15 * 60 * 1_000L
    }
}

internal fun startupSyncDelayMillis(hasCachedData: Boolean): Long =
    if (hasCachedData) SyncScheduler.STARTUP_SYNC_DELAY_MILLIS else 0L

/** Never synced means that the first sync is still running in the foreground: leave it alone. */
internal fun isStaleOnReturn(lastSyncAt: Long?, nowMillis: Long): Boolean =
    lastSyncAt != null && nowMillis - lastSyncAt >= SyncScheduler.STALE_ON_RETURN_MILLIS

/**
 * A waiting run (no network, or up to hours of retry delay) is replaced so that the new one starts
 * now. A running one is kept: it is already doing the work, and cancelling it between a request and
 * its bookkeeping could send a queued change twice.
 */
internal fun immediateSyncPolicy(current: List<WorkInfo.State>): ExistingWorkPolicy =
    if (WorkInfo.State.RUNNING in current) ExistingWorkPolicy.KEEP else ExistingWorkPolicy.REPLACE

/** Whether this is a refresh the user asked for that is queued but not running. */
internal fun WorkInfo.isWaitingRefresh(): Boolean =
    state == WorkInfo.State.ENQUEUED && SyncScheduler.TAG_USER_REQUESTED in tags

internal fun syncRequest(preferences: SyncPreferences, userRequested: Boolean): OneTimeWorkRequest =
    OneTimeWorkRequestBuilder<SyncWorker>()
        .setConstraints(syncConstraints(preferences, userRequested))
        .setInputData(workDataOf(SyncScheduler.KEY_USER_REQUESTED to userRequested))
        .apply { if (userRequested) addTag(SyncScheduler.TAG_USER_REQUESTED) }
        .setBackoffCriteria(
            BackoffPolicy.EXPONENTIAL,
            SyncScheduler.BACKOFF_DELAY_MINUTES,
            TimeUnit.MINUTES,
        )
        .build()

internal fun shoppingPushRequest(preferences: SyncPreferences): OneTimeWorkRequest =
    pushRequest<ShoppingPushWorker>(preferences)

internal fun timelinePushRequest(preferences: SyncPreferences): OneTimeWorkRequest =
    pushRequest<TimelinePushWorker>(preferences)

private inline fun <reified W : ListenableWorker> pushRequest(
    preferences: SyncPreferences
): OneTimeWorkRequest =
    OneTimeWorkRequestBuilder<W>()
        .setConstraints(syncConstraints(preferences, userRequested = false))
        .setBackoffCriteria(
            BackoffPolicy.EXPONENTIAL,
            SyncScheduler.PUSH_BACKOFF_DELAY_SECONDS,
            TimeUnit.SECONDS,
        )
        .build()

internal fun photosRequest(): OneTimeWorkRequest =
    OneTimeWorkRequestBuilder<PhotoSyncWorker>()
        .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.UNMETERED).build())
        .build()

private fun syncConstraints(preferences: SyncPreferences, userRequested: Boolean): Constraints =
    Constraints.Builder()
        .setRequiredNetworkType(
            SyncNetworkPolicy.requiredNetworkType(preferences.useMobileData, userRequested)
        )
        .build()
