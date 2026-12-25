package dev.pschmitt.syncwich.ui.common

import androidx.compose.foundation.layout.BoxScope
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier

/** Sends changes that wait on this phone, if there are any. Set by the activity. */
val LocalSendUnsent = staticCompositionLocalOf<() -> Unit> { {} }

/** Pulling reloads the list and also sends whatever still waits on this phone. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RefreshBox(
    isRefreshing: Boolean,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit,
) {
    val sendUnsent = LocalSendUnsent.current
    PullToRefreshBox(
        isRefreshing = isRefreshing,
        onRefresh = {
            onRefresh()
            sendUnsent()
        },
        modifier = modifier,
        content = content,
    )
}
