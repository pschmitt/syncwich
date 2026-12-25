package dev.pschmitt.syncwich.ui.common

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

/** State for a best-effort network refresh that never replaces the Room-backed read path. */
data class RefreshState(val isRefreshing: Boolean = false, val errorMessage: String? = null)

/** A deliberately non-technical message for a failed background refresh. */
fun refreshErrorMessage(result: Result<Unit>): String? =
    result.exceptionOrNull()?.let { "Couldn't refresh. Showing saved data. Check your connection." }

@Composable
fun RefreshErrorBanner(
    errorMessage: String?,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (errorMessage == null) return

    Surface(
        color = MaterialTheme.colorScheme.errorContainer,
        contentColor = MaterialTheme.colorScheme.onErrorContainer,
        shape = MaterialTheme.shapes.large,
        modifier =
            modifier.padding(horizontal = 16.dp, vertical = 8.dp).semantics {
                liveRegion = LiveRegionMode.Polite
            },
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.weight(1f).padding(vertical = 8.dp),
            ) {
                Icon(
                    imageVector = Icons.Filled.CloudOff,
                    contentDescription = null,
                    modifier = Modifier.padding(end = 8.dp),
                )
                Text(text = errorMessage, style = MaterialTheme.typography.bodySmall)
            }
            IconTextButton(text = "Retry", icon = Icons.Filled.Refresh, onClick = onRetry)
        }
    }
}

/** For a refresh that will still happen, so it does not look like an error. */
@Composable
fun RefreshWaitingBanner(message: String, modifier: Modifier = Modifier) {
    Surface(
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        shape = MaterialTheme.shapes.large,
        modifier =
            modifier.padding(horizontal = 16.dp, vertical = 8.dp).semantics {
                liveRegion = LiveRegionMode.Polite
            },
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                imageVector = Icons.Filled.Schedule,
                contentDescription = null,
                modifier = Modifier.padding(end = 8.dp),
            )
            Text(text = message, style = MaterialTheme.typography.bodySmall)
        }
    }
}
