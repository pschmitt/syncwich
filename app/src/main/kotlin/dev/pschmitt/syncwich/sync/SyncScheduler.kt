package dev.pschmitt.syncwich.sync

import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import dev.pschmitt.syncwich.data.repository.RecipeRepository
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
) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var startupJob: Job? = null
    private val connectedConstraints =
        Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

    fun schedulePeriodic() {
        scope.launch { enqueuePeriodic(settingsRepository.syncPreferences.first()) }
    }

    private fun enqueuePeriodic(preferences: SyncPreferences) {
        val request =
            PeriodicWorkRequestBuilder<SyncWorker>(
                    preferences.syncIntervalHours.toLong(),
                    TimeUnit.HOURS,
                )
                .setConstraints(syncConstraints(preferences))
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
            enqueueNow(syncConstraints(settingsRepository.syncPreferences.first()))
        }
    }

    /** Enqueues the automatic process-start pass only when the user has enabled it. */
    fun scheduleStartupIfEnabled() {
        startupJob?.cancel()
        startupJob = scope.launch {
            if (settingsRepository.syncOnAppStart.first()) {
                val hasCachedData =
                    recipeRepository.observeRecipes().first().isNotEmpty() ||
                        settingsRepository.initialSyncCompleted.first()
                delay(startupSyncDelayMillis(hasCachedData))
                enqueueStartup(settingsRepository.syncPreferences.first())
            } else {
                workManager.cancelUniqueWork(STARTUP_WORK_NAME)
            }
        }
    }

    /**
     * Refreshes a cache that went stale while the app stayed in memory. The process-start pass does
     * not cover that, because Android can keep the process for days. Does nothing while that pass
     * is still being prepared or when the user turned off syncing on app start.
     */
    fun syncIfStale() {
        if (startupJob?.isActive == true) return
        startupJob = scope.launch {
            if (!settingsRepository.isConfigured) return@launch
            if (!settingsRepository.syncOnAppStart.first()) return@launch
            if (!isStaleOnReturn(settingsRepository.lastSyncAt.first(), System.currentTimeMillis()))
                return@launch
            enqueueNow(syncConstraints(settingsRepository.syncPreferences.first()))
        }
    }

    private fun enqueueStartup(preferences: SyncPreferences) =
        enqueueOneOff(syncConstraints(preferences), ExistingWorkPolicy.KEEP)

    /** Starts now, even when an earlier attempt still waits for its retry delay. */
    private suspend fun enqueueNow(constraints: Constraints) {
        val current =
            workManager.getWorkInfosForUniqueWorkFlow(STARTUP_WORK_NAME).first().map { it.state }
        enqueueOneOff(constraints, immediateSyncPolicy(current))
    }

    private fun enqueueOneOff(constraints: Constraints, policy: ExistingWorkPolicy) {
        val request =
            OneTimeWorkRequestBuilder<SyncWorker>()
                .setConstraints(constraints)
                .setBackoffCriteria(
                    BackoffPolicy.EXPONENTIAL,
                    BACKOFF_DELAY_MINUTES,
                    TimeUnit.MINUTES,
                )
                .build()
        workManager.enqueueUniqueWork(STARTUP_WORK_NAME, policy, request)
    }

    /**
     * Sends queued shopping-list changes as soon as there is a connection. A new request replaces a
     * waiting or running one, so a fresh change is never stuck behind a retry delay; interrupting a
     * pass is safe because the queue recognizes what already arrived.
     */
    fun sendShoppingChanges() {
        val request =
            OneTimeWorkRequestBuilder<ShoppingPushWorker>()
                .setConstraints(connectedConstraints)
                .setBackoffCriteria(
                    BackoffPolicy.EXPONENTIAL,
                    PUSH_BACKOFF_DELAY_SECONDS,
                    TimeUnit.SECONDS,
                )
                .build()
        workManager.enqueueUniqueWork(
            SHOPPING_PUSH_WORK_NAME,
            ExistingWorkPolicy.REPLACE,
            request,
        )
    }

    /** Queues the non-blocking full pass for an explicit refresh. */
    fun syncAll() {
        scheduleStartup()
    }

    /** Removes a queued startup pass when the first sync is being run in the foreground. */
    fun cancelStartup() {
        startupJob?.cancel()
        startupJob = null
        workManager.cancelUniqueWork(STARTUP_WORK_NAME)
    }

    private fun syncConstraints(preferences: SyncPreferences): Constraints =
        Constraints.Builder()
            .setRequiredNetworkType(
                SyncNetworkPolicy.requiredNetworkType(
                    syncOnlyOnWifi = preferences.syncOnlyOnWifi,
                    syncWhileRoaming = preferences.syncWhileRoaming,
                )
            )
            .build()

    companion object {
        const val PERIODIC_WORK_NAME = "syncwich_periodic_sync"
        const val STARTUP_WORK_NAME = "syncwich_startup_sync"
        const val SHOPPING_PUSH_WORK_NAME = "syncwich_shopping_push"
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
