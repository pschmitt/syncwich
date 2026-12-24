package dev.pschmitt.syncwich.ui.settings

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.pschmitt.syncwich.data.backup.BackupFormatException
import dev.pschmitt.syncwich.data.backup.BackupLosesChangesException
import dev.pschmitt.syncwich.data.backup.BackupManager
import dev.pschmitt.syncwich.data.backup.BackupPasswordRequiredException
import dev.pschmitt.syncwich.data.backup.BackupScheduler
import dev.pschmitt.syncwich.data.backup.BackupWrongPasswordException
import dev.pschmitt.syncwich.data.backup.RestoreResult
import dev.pschmitt.syncwich.data.backup.RestoredOfflineData
import dev.pschmitt.syncwich.data.repository.UnsentChanges
import dev.pschmitt.syncwich.data.settings.BackupFrequency
import dev.pschmitt.syncwich.data.settings.SettingsRepository
import dev.pschmitt.syncwich.sync.SyncScheduler
import javax.inject.Inject
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

sealed interface BackupOperationState {
    data object Idle : BackupOperationState

    data object Working : BackupOperationState

    data class PasswordRequired(val uri: Uri) : BackupOperationState

    /** Restoring loses changes that were not sent yet. */
    data class ConfirmRestore(
        val uri: Uri,
        val password: String?,
        val unsentChanges: UnsentChanges,
    ) : BackupOperationState

    data class Success(val message: String) : BackupOperationState

    data class Error(val message: String) : BackupOperationState
}

@HiltViewModel
class BackupSettingsViewModel
@Inject
constructor(
    val settingsRepository: SettingsRepository,
    private val backupManager: BackupManager,
    private val backupScheduler: BackupScheduler,
    private val syncScheduler: SyncScheduler,
) : ViewModel() {
    private val _operation = MutableStateFlow<BackupOperationState>(BackupOperationState.Idle)
    val operation: StateFlow<BackupOperationState> = _operation.asStateFlow()

    fun export(uri: Uri, password: String?, includeCache: Boolean) {
        viewModelScope.launch {
            _operation.value = BackupOperationState.Working
            runCatching { backupManager.write(uri, password, includeCache) }
                .onSuccess {
                    settingsRepository.recordBackupSuccess()
                    _operation.value = BackupOperationState.Success("Backup created")
                }
                .onFailure { _operation.value = BackupOperationState.Error(it.toUserMessage()) }
        }
    }

    fun setIncludeCache(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setBackupIncludeCache(enabled) }
    }

    fun restore(uri: Uri, password: String? = null, loseUnsentChanges: Boolean = false) {
        viewModelScope.launch {
            _operation.value = BackupOperationState.Working
            // A restore can replace this screen, but still has to be finished.
            withContext(NonCancellable) {
                try {
                    val result = backupManager.restore(uri, password, loseUnsentChanges)
                    backupScheduler.schedule()
                    // The restored settings (including the sync network policy) are already in
                    // effect at this point, so scheduleStartup()'s WorkManager constraints honor
                    // whatever the restore brought back (e.g. mobile data off).
                    syncScheduler.schedulePeriodic()
                    // Without offline data the first-sync screen loads everything instead.
                    if (result.offlineData != RestoredOfflineData.Missing) {
                        syncScheduler.scheduleStartup()
                    }
                    _operation.value = BackupOperationState.Success(restoredMessage(result))
                } catch (_: BackupPasswordRequiredException) {
                    _operation.value = BackupOperationState.PasswordRequired(uri)
                } catch (question: BackupLosesChangesException) {
                    _operation.value =
                        BackupOperationState.ConfirmRestore(uri, password, question.unsentChanges)
                } catch (error: Exception) {
                    _operation.value = BackupOperationState.Error(error.toUserMessage())
                }
            }
        }
    }

    fun consumeOperation() {
        _operation.value = BackupOperationState.Idle
    }

    fun setEnabled(enabled: Boolean) {
        viewModelScope.launch {
            settingsRepository.setScheduledBackupEnabled(enabled)
            backupScheduler.schedule()
        }
    }

    fun setFrequency(frequency: BackupFrequency) {
        viewModelScope.launch {
            settingsRepository.setScheduledBackupFrequency(frequency)
            backupScheduler.schedule()
        }
    }

    fun setFolderUri(uri: Uri?) {
        viewModelScope.launch {
            uri?.let {
                runCatching { settingsRepository.setScheduledBackupFolderUri(it.toString()) }
            } ?: settingsRepository.setScheduledBackupFolderUri(null)
            backupScheduler.schedule()
        }
    }

    fun setPassword(password: String) {
        settingsRepository.setScheduledBackupPassword(password.takeIf(String::isNotEmpty))
    }

    private fun Throwable.toUserMessage(): String =
        when (this) {
            is BackupPasswordRequiredException -> "This backup needs its password."
            is BackupWrongPasswordException -> "That backup password is incorrect."
            is BackupFormatException -> message ?: "The backup file is not valid."
            else -> message?.takeIf(String::isNotBlank) ?: "The backup operation failed."
        }
}

internal fun restoredMessage(result: RestoreResult): String {
    val restored = "Restored Syncwich backup from ${result.manifest.appVersionName}."
    return when (result.offlineData) {
        RestoredOfflineData.FromBackup -> restored
        RestoredOfflineData.Kept ->
            "$restored The offline data wasn't in the backup. What was already on this phone is " +
                "still here and is loaded again."
        RestoredOfflineData.Missing ->
            "$restored The offline data wasn't in the backup and is loaded again."
    }
}
