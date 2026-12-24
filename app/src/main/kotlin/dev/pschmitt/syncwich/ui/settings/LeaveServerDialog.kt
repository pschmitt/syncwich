package dev.pschmitt.syncwich.ui.settings

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp

/** The wording of a question whose answer may discard shopping-list changes. */
internal data class LeaveServerPrompt(
    val title: String,
    val text: String,
    val stay: String,
    val leave: String,
)

private const val REMOVED_DATA = "Your saved connection and offline recipe cache will be removed."

internal fun signOutPrompt(unsentChanges: Int): LeaveServerPrompt =
    if (unsentChanges == 0) {
        LeaveServerPrompt("Sign out?", REMOVED_DATA, stay = "Cancel", leave = "Sign out")
    } else {
        LeaveServerPrompt(
            title = "Sign out and lose changes?",
            text =
                "${unsentChangesText(unsentChanges)} Stay signed in until they are sent, " +
                    "or they are lost. $REMOVED_DATA",
            stay = "Stay signed in",
            leave = "Sign out and lose them",
        )
    }

internal fun serverSwitchPrompt(unsentChanges: Int): LeaveServerPrompt =
    LeaveServerPrompt(
        title = "Switch server and lose changes?",
        text =
            "${unsentChangesText(unsentChanges)} Stay on the current server until they are sent, " +
                "or they are lost.",
        stay = "Stay on this server",
        leave = "Switch and lose them",
    )

private fun unsentChangesText(count: Int): String =
    if (count == 1) "1 shopping-list change has not been sent to Mealie yet."
    else "$count shopping-list changes have not been sent to Mealie yet."

@Composable
internal fun LeaveServerDialog(
    prompt: LeaveServerPrompt,
    leaveIcon: ImageVector,
    onStay: () -> Unit,
    onLeave: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onStay,
        title = { Text(prompt.title) },
        text = { Text(prompt.text) },
        dismissButton = { DialogButton(prompt.stay, Icons.Filled.Close, onStay) },
        confirmButton = { DialogButton(prompt.leave, leaveIcon, onLeave) },
    )
}

@Composable
private fun DialogButton(label: String, icon: ImageVector, onClick: () -> Unit) {
    TextButton(onClick = onClick) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(18.dp))
        Text(label, modifier = Modifier.padding(start = 8.dp))
    }
}
