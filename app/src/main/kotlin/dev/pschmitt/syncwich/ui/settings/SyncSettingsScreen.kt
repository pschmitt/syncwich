package dev.pschmitt.syncwich.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.SignalCellularAlt
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SyncSettingsScreen(
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: SettingsViewModel,
) {
    val preferences by viewModel.syncPreferences.collectAsStateWithLifecycle()
    val status by viewModel.syncStatus.collectAsStateWithLifecycle()
    val unsent by viewModel.unsentChanges.collectAsStateWithLifecycle()
    val isSyncWaiting by viewModel.isSyncWaiting.collectAsStateWithLifecycle()

    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = { Text("Sync") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
            )
        },
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(innerPadding),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item {
                SyncStatusCard(
                    status = status,
                    unsent = unsent,
                    isSyncWaiting = isSyncWaiting,
                    onSendNow = viewModel::sendUnsentChanges,
                    onDiscardRefused = viewModel::discardRefusedEntries,
                )
            }
            item {
                SyncToggleRow(
                    title = "Use mobile data",
                    subtitle = mobileDataText(preferences.useMobileData),
                    checked = preferences.useMobileData,
                    onCheckedChange = viewModel::setUseMobileData,
                    icon = Icons.Filled.SignalCellularAlt,
                )
            }
            item {
                SyncToggleRow(
                    title = "Keep photos on this phone",
                    subtitle = "Downloaded over Wi-Fi, so they open without a connection",
                    checked = preferences.keepPhotos,
                    onCheckedChange = viewModel::setKeepPhotos,
                    icon = Icons.Filled.Download,
                )
            }
        }
    }
}

@Composable
private fun SyncToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
) {
    ListItem(
        leadingContent = { Icon(icon, contentDescription = null) },
        headlineContent = { Text(title) },
        supportingContent = { Text(subtitle) },
        trailingContent = {
            Switch(
                checked = checked,
                onCheckedChange = onCheckedChange,
                modifier = Modifier.semantics { contentDescription = title },
            )
        },
    )
}

internal fun mobileDataText(useMobileData: Boolean): String =
    if (useMobileData) "Photos still wait for Wi-Fi. No background sync while roaming."
    else "Sync waits for Wi-Fi. Pulling to refresh still works, without photos."
