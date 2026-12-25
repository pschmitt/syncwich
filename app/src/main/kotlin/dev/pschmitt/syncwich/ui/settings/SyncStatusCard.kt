package dev.pschmitt.syncwich.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.SyncProblem
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import dev.pschmitt.syncwich.data.repository.UnsentChanges
import dev.pschmitt.syncwich.sync.SyncStatus
import dev.pschmitt.syncwich.sync.SyncStatusState
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.concurrent.TimeUnit

/** How the last sync went. The start page only mentions sync when it needs attention. */
@Composable
internal fun SyncStatusCard(
    status: SyncStatus,
    unsent: UnsentChanges,
    isSyncWaiting: Boolean,
    onSendNow: () -> Unit,
    onDiscardRefused: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Card(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val icon = syncStatusIcon(status, unsent)
            if (icon == null) {
                CircularProgressIndicator(modifier = Modifier.size(24.dp), strokeWidth = 2.dp)
            } else {
                Icon(
                    icon,
                    contentDescription = null,
                    tint =
                        if (icon == Icons.Filled.SyncProblem) MaterialTheme.colorScheme.error
                        else MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(24.dp),
                )
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    when {
                        status.state != SyncStatusState.SYNCED -> syncStatusHeadline(status)
                        unsent.total > 0 -> "Waiting to send"
                        unsent.refusedMadeThis > 0 -> "Not everything was accepted"
                        else -> syncStatusHeadline(status)
                    },
                    style = MaterialTheme.typography.titleMedium,
                )
                Text(
                    syncStatusDetails(status),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (unsent.total > 0) {
                    Text(
                        unsentChangesText(unsent),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (isSyncWaiting) {
                        Text(
                            "Goes out as soon as there is a connection.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else if (status.state != SyncStatusState.SYNCING) {
                        CardAction("Send now", Icons.Filled.CloudUpload, onSendNow)
                    }
                }
                refusedEntriesText(unsent.refusedMadeThis)?.let {
                    Text(
                        it,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                    CardAction(
                        if (unsent.refusedMadeThis == 1) "Remove entry" else "Remove entries",
                        Icons.Filled.Delete,
                        onDiscardRefused,
                    )
                }
            }
        }
    }
}

@Composable
private fun CardAction(text: String, icon: ImageVector, onClick: () -> Unit) {
    // Lines the icon up with the text above.
    TextButton(onClick = onClick, modifier = Modifier.offset(x = (-12).dp)) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text(text)
    }
}

/** The tick only stands for "everything is on both sides"; null while syncing. */
internal fun syncStatusIcon(status: SyncStatus, unsent: UnsentChanges): ImageVector? =
    when (status.state) {
        SyncStatusState.SYNCING -> null
        SyncStatusState.ERROR -> Icons.Filled.SyncProblem
        SyncStatusState.STALE -> Icons.Filled.History
        SyncStatusState.NEVER_SYNCED -> Icons.Filled.CloudOff
        SyncStatusState.SYNCED ->
            when {
                unsent.total > 0 -> Icons.Filled.CloudUpload
                unsent.refusedMadeThis > 0 -> Icons.Filled.SyncProblem
                else -> Icons.Filled.CloudDone
            }
    }

internal fun syncStatusHeadline(status: SyncStatus): String =
    when (status.state) {
        SyncStatusState.SYNCING -> status.currentMessage ?: "Syncing recipes…"
        SyncStatusState.ERROR -> "Sync failed"
        SyncStatusState.STALE -> "Cache may be stale"
        SyncStatusState.NEVER_SYNCED ->
            if (status.hasCachedData) "Saved recipes ready" else "Not synced yet"
        SyncStatusState.SYNCED -> "Synced"
    }

internal fun syncStatusDetails(
    status: SyncStatus,
    nowMillis: Long = System.currentTimeMillis(),
): String =
    when (status.state) {
        SyncStatusState.SYNCING -> "Updating the cache; saved recipes remain available."
        SyncStatusState.ERROR ->
            status.errorMessage ?: "Showing saved data. Check your connection and try again."
        SyncStatusState.STALE ->
            "${formatRelativeSyncTime(status.lastSyncAt, nowMillis)}. Sync when a connection is available."
        SyncStatusState.NEVER_SYNCED ->
            if (status.hasCachedData) {
                "Showing saved recipes; updates will be checked in the background."
            } else {
                "No successful sync yet. Cached content will stay available offline."
            }
        SyncStatusState.SYNCED -> formatRelativeSyncTime(status.lastSyncAt, nowMillis)
    }

internal fun formatRelativeSyncTime(lastSyncAt: Long?, nowMillis: Long): String {
    if (lastSyncAt == null) return "Last synced: never"
    val deltaMillis = (nowMillis - lastSyncAt).coerceAtLeast(0)
    val minutes = TimeUnit.MILLISECONDS.toMinutes(deltaMillis)
    val hours = TimeUnit.MILLISECONDS.toHours(deltaMillis)
    val days = TimeUnit.MILLISECONDS.toDays(deltaMillis)
    return when {
        minutes < 1 -> "Last synced just now"
        minutes < 60 -> "Last synced ${minutes}m ago"
        hours < 24 -> "Last synced ${hours}h ago"
        days < 7 -> "Last synced ${days}d ago"
        else ->
            "Last synced on " +
                DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)
                    .withZone(ZoneId.systemDefault())
                    .format(Instant.ofEpochMilli(lastSyncAt))
    }
}
