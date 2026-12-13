package app.smsorganizer.feature.inbox.components

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Done
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import app.smsorganizer.core.model.Category
import app.smsorganizer.feature.inbox.InboxTestTags
import app.smsorganizer.feature.inbox.R

/**
 * The bar that replaces the inbox's own while a selection is live
 * (step 1.7d, FR-M18).
 *
 * A separate file for the reason step 1.6d moved the conversation screen's bar
 * into one: `InboxScreen.kt` is at detekt's eleven-function limit, and a bar is
 * the part of a screen that is least about the screen.
 *
 * It offers **Delete and Mark read and nothing else**. Archive is FR-M15 and
 * arrives in phase 2.5, so there is nothing to archive into; forwarding is
 * deliberately absent, because FR-M18 asks to forward *a* message and a
 * selection of five has no single body (ADR-0011).
 *
 * @param count what the title says, and the reason this is a plural resource:
 *   "1 selected" and "3 selected" are different sentences in Hindi too.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SelectionTopBar(
    count: Int,
    onClearSelection: () -> Unit,
    onDeleteSelected: () -> Unit,
    onMarkSelectedRead: () -> Unit,
    moveTargets: List<Category>,
    onMoveSelected: (Category) -> Unit,
) {
    TopAppBar(
        modifier = Modifier.testTag(InboxTestTags.SELECTION_BAR),
        // Its own colour, so that being in selection mode is visible before
        // reading anything -- the one state of this screen where a tap on a row
        // does something other than open it.
        colors =
            TopAppBarDefaults.topAppBarColors(
                containerColor = MaterialTheme.colorScheme.secondaryContainer,
            ),
        navigationIcon = {
            IconButton(
                onClick = onClearSelection,
                modifier = Modifier.testTag(InboxTestTags.CLEAR_SELECTION),
            ) {
                Icon(
                    imageVector = Icons.Filled.Close,
                    // No words of its own, so this is what TalkBack reads
                    // (TC-UI-03).
                    contentDescription = stringResource(R.string.inbox_leave_selection),
                )
            }
        },
        title = {
            Text(
                text = pluralStringResource(R.plurals.inbox_selected_count, count, count),
                modifier = Modifier.testTag(InboxTestTags.SELECTION_COUNT),
            )
        },
        actions = {
            // Absent, not disabled, when nothing selected can move (every row a
            // group): a disabled control says "not yet", and for a group it is "never".
            if (moveTargets.isNotEmpty()) MoveMenu(moveTargets, onMoveSelected)
            IconButton(
                onClick = onMarkSelectedRead,
                modifier = Modifier.testTag(InboxTestTags.MARK_SELECTED_READ),
            ) {
                Icon(
                    imageVector = Icons.Filled.Done,
                    contentDescription = stringResource(R.string.inbox_mark_read),
                )
            }
            IconButton(
                onClick = onDeleteSelected,
                modifier = Modifier.testTag(InboxTestTags.DELETE_SELECTED),
            ) {
                Icon(
                    imageVector = Icons.Filled.Delete,
                    contentDescription = stringResource(R.string.inbox_delete),
                )
            }
        },
    )
}

/** "Move to...": one entry per tab the selection is not already in (FR-S5). */
@Composable
private fun MoveMenu(
    targets: List<Category>,
    onMove: (Category) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    IconButton(
        onClick = { open = true },
        modifier = Modifier.testTag(InboxTestTags.MOVE_SELECTED),
    ) {
        Icon(
            imageVector = Icons.AutoMirrored.Filled.ArrowForward,
            contentDescription = stringResource(R.string.inbox_move_to),
        )
    }
    DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
        targets.forEach { category ->
            DropdownMenuItem(
                text = { Text(stringResource(category.tabNameRes())) },
                onClick = {
                    open = false
                    onMove(category)
                },
                modifier = Modifier.testTag(InboxTestTags.moveTarget(category)),
            )
        }
    }
}
