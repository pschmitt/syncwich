package dev.pschmitt.syncwich.sync

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import dev.pschmitt.syncwich.data.settings.SettingsRepository
import kotlinx.coroutines.flow.first

/**
 * Stores the photos of cached recipes on the device. Separate from [SyncWorker] so that recipes can
 * sync on mobile data while their photos wait for Wi-Fi: WorkManager starts this only on an
 * unmetered network, and stops and repeats it when that network goes away. Photos that are already
 * stored are not downloaded again, and one that fails is tried again after the next sync.
 */
@HiltWorker
class PhotoSyncWorker
@AssistedInject
constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val settingsRepository: SettingsRepository,
    private val recipeImagePrefetcher: RecipeImagePrefetcher,
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        if (
            settingsRepository.isConfigured && settingsRepository.syncPreferences.first().keepPhotos
        ) {
            recipeImagePrefetcher.prefetchCachedRecipeImages(
                settingsRepository.credentials.value.serverUrl
            )
        }
        return Result.success()
    }
}
