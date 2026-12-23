package dev.pschmitt.syncwich.sync

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import dev.pschmitt.syncwich.data.repository.ShoppingListRepository
import dev.pschmitt.syncwich.data.settings.SettingsRepository

/** Sends shopping-list changes made on this device, without waiting for the next full sync. */
@HiltWorker
class ShoppingPushWorker
@AssistedInject
constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val shoppingListRepository: ShoppingListRepository,
    private val settingsRepository: SettingsRepository,
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result =
        when {
            !settingsRepository.isConfigured -> Result.success()
            shoppingListRepository.syncPendingChanges().isSuccess -> Result.success()
            // The regular sync tries again after that, so this does not retry forever.
            runAttemptCount < MAX_RETRY_ATTEMPTS -> Result.retry()
            else -> Result.failure()
        }

    private companion object {
        const val MAX_RETRY_ATTEMPTS = 5
    }
}
