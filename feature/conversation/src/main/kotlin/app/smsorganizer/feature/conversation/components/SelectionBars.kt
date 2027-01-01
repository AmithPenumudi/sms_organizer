package app.smsorganizer.feature.conversation.components

import androidx.compose.foundation.layout.Column
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Done
import androidx.compose.material.icons.filled.Email
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Snackbar
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import app.smsorganizer.core.designsystem.CallWarningBanner
import app.smsorganizer.feature.conversation.ConversationTestTags
import app.smsorganizer.feature.conversation.ConversationUiState
import app.smsorganizer.feature.conversation.R

/**
 * The bar that replaces the thread's own while messages are selected
 * (step 1.7d, FR-M18, TC-SEL-02).
 *
 * A second copy of the inbox's bar rather than one shared component, because
 * `feature:inbox` and `feature:conversation` cannot see each other
 * (`tools/check-module-boundaries.py`) and the only place that could hold one
 * is `core:designsystem` -- where it would have to take all five of its strings
 * as parameters to stay free of either feature's resources. Two forty-line
 * bars with different actions is the cheaper of the two. If a third appears,
 * that is the point at which it moves.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MessageSelectionBar(
    count: Int,
    onClearSelection: () -> Unit,
    onDeleteSelected: () -> Unit,
    onMarkSelectedRead: () -> Unit,
    onMarkSelectedUnread: () -> Unit = {},
) {
    TopAppBar(
        modifier = Modifier.testTag(ConversationTestTags.SELECTION_BAR),
        colors =
            TopAppBarDefaults.topAppBarColors(
                containerColor = MaterialTheme.colorScheme.secondaryContainer,
            ),
        navigationIcon = {
            IconButton(
                onClick = onClearSelection,
                modifier = Modifier.testTag(ConversationTestTags.CLEAR_SELECTION),
            ) {
                Icon(
                    imageVector = Icons.Filled.Close,
                    contentDescription = stringResource(R.string.conversation_leave_selection),
                )
            }
        },
        title = {
            Text(
                text = pluralStringResource(R.plurals.conversation_selected_count, count, count),
                modifier = Modifier.testTag(ConversationTestTags.SELECTION_COUNT),
            )
        },
        actions = {
            IconButton(
                onClick = onMarkSelectedRead,
                modifier = Modifier.testTag(ConversationTestTags.MARK_SELECTED_READ),
            ) {
                Icon(
                    imageVector = Icons.Filled.Done,
                    contentDescription = stringResource(R.string.conversation_mark_read),
                )
            }
            IconButton(
                onClick = onMarkSelectedUnread,
                modifier = Modifier.testTag(ConversationTestTags.MARK_SELECTED_UNREAD),
            ) {
                Icon(
                    imageVector = Icons.Filled.Email,
                    contentDescription = stringResource(R.string.conversation_mark_unread),
                )
            }
            IconButton(
                onClick = onDeleteSelected,
                modifier = Modifier.testTag(ConversationTestTags.DELETE_SELECTED),
            ) {
                Icon(
                    imageVector = Icons.Filled.Delete,
                    contentDescription = stringResource(R.string.conversation_delete),
                )
            }
        },
    )
}

/**
 * The undo offer for deleted messages, drawn from the pending delete itself.
 *
 * The inbox's reasoning, unchanged (step 1.6c): a `SnackbarHostState`'s own
 * duration would be a second timer for one window, and two timers for one
 * window eventually disagree.
 */
@Composable
internal fun MessageUndoBar(
    count: Int,
    onUndoDelete: () -> Unit,
) {
    if (count <= 0) return
    Snackbar(
        modifier = Modifier.testTag(ConversationTestTags.UNDO_BAR),
        action = {
            TextButton(
                onClick = onUndoDelete,
                modifier = Modifier.testTag(ConversationTestTags.UNDO),
            ) {
                Text(stringResource(R.string.conversation_undo))
            }
        },
    ) {
        Text(pluralStringResource(R.plurals.conversation_messages_deleted, count, count))
    }
}

/**
 * The thread's own bar, or the selection's -- never both (step 1.7d).
 *
 * A composable of its own because `ConversationScreen` is at detekt's
 * sixty-line limit, and because the choice is worth having a name: the
 * selection count *replaces* the title rather than sitting beside it, so the
 * actions on screen are always the ones that apply to what is selected.
 */
@Composable
internal fun ThreadBar(
    state: ConversationUiState,
    onBack: () -> Unit,
    onBlockSender: () -> Unit,
    onClearSelection: () -> Unit,
    onDeleteSelected: () -> Unit,
    onMarkSelectedRead: () -> Unit,
    onWhyThisCategory: (() -> Unit)? = null,
    organise: ThreadOrganise? = null,
    onMarkSelectedUnread: () -> Unit = {},
) {
    Column {
        if (state.isSelecting) {
            MessageSelectionBar(
                count = state.selected.size,
                onClearSelection = onClearSelection,
                onDeleteSelected = onDeleteSelected,
                onMarkSelectedRead = onMarkSelectedRead,
                onMarkSelectedUnread = onMarkSelectedUnread,
            )
        } else {
            ConversationTopBar(
                title = state.title,
                canBlockSender = state.canBlockSender,
                // 1.7c's contacts item lives in this bar's sender overflow, so it
                // is on screen exactly when the thread's own bar is -- which is
                // the right answer: adding a sender to contacts is about one
                // sender, and a selection is about some messages.
                contactTarget = state.contactTarget,
                onBack = onBack,
                onBlockSender = onBlockSender,
                onWhyThisCategory = onWhyThisCategory.takeIf { state.messages.isNotEmpty() },
                organise = organise,
            )
        }
        // FR-S10: any bubble below can hold a one-time code, selecting or not.
        CallWarningBanner()
    }
}
