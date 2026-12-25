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
import dev.pschmitt.syncwich.data.repository.UnsentChanges

/** The wording of a question whose answer may discard unsent changes. */
internal data class LeaveServerPrompt(
    val title: String,
    val text: String,
    val stay: String,
    val leave: String,
)

private const val REMOVED_DATA = "Your saved connection and offline recipe cache will be removed."

internal fun signOutPrompt(unsentChanges: UnsentChanges): LeaveServerPrompt =
    if (unsentChanges.total == 0) {
        LeaveServerPrompt(
            "Sign out?",
            listOfNotNull(refusedEntriesText(unsentChanges.refusedMadeThis), REMOVED_DATA)
                .joinToString(" "),
            stay = "Cancel",
            leave = "Sign out",
        )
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

internal fun serverSwitchPrompt(unsentChanges: UnsentChanges): LeaveServerPrompt =
    LeaveServerPrompt(
        title = "Switch server and lose changes?",
        text =
            "${unsentChangesText(unsentChanges)} Stay on the current server until they are sent, " +
                "or they are lost.",
        stay = "Stay on this server",
        leave = "Switch and lose them",
    )

internal fun restorePrompt(unsentChanges: UnsentChanges): LeaveServerPrompt =
    LeaveServerPrompt(
        title = "Restore and lose changes?",
        text =
            "${unsentChangesText(unsentChanges)} Restore the backup after they are sent, " +
                "or they are lost.",
        stay = "Don't restore",
        leave = "Restore and lose them",
    )

/** For example "3 shopping changes and 1 rating haven't been sent yet." */
internal fun unsentChangesText(changes: UnsentChanges): String {
    val kinds =
        listOf(
                changes.shopping to ("shopping change" to "shopping changes"),
                changes.favorites to ("favorite" to "favorites"),
                changes.ratings to ("rating" to "ratings"),
                changes.madeThis to ("“I made this” entry" to "“I made this” entries"),
            )
            .filter { (count, _) -> count > 0 }
            .map { (count, names) -> "$count ${if (count == 1) names.first else names.second}" }
    val list =
        if (kinds.size < 2) kinds.joinToString()
        else kinds.dropLast(1).joinToString() + " and " + kinds.last()
    return "$list ${if (changes.total == 1) "hasn't" else "haven't"} been sent yet."
}

/** Null when there are none. */
internal fun refusedEntriesText(count: Int): String? =
    when (count) {
        0 -> null
        1 -> "Mealie didn't accept 1 “I made this” entry. It is only on this phone."
        else -> "Mealie didn't accept $count “I made this” entries. They are only on this phone."
    }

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
