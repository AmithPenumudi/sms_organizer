package app.smsorganizer.feature.inbox.components

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.unit.dp
import app.smsorganizer.core.designsystem.OrganiseIcons
import app.smsorganizer.core.designsystem.components.ScopeHeader
import app.smsorganizer.core.model.Category
import app.smsorganizer.core.model.ContactTarget
import app.smsorganizer.feature.inbox.InboxTestTags
import app.smsorganizer.feature.inbox.R
import app.smsorganizer.core.designsystem.R as DesignR

/**
 * The bar that replaces the inbox's own while a selection is live
 * (step 1.7d, FR-M18).
 *
 * A separate file for the reason step 1.6d moved the conversation screen's bar
 * into one: `InboxScreen.kt` is at detekt's eleven-function limit, and a bar is
 * the part of a screen that is least about the screen.
 *
 * It offers Archive and Delete as icons, and Pin, Mute, Mark read, the contacts entry and *Move to...* in an overflow
 * (step 2.5a): four icons left "1 selected" three lines tall at 320 dp (the baseline showed it). Forwarding is
 * deliberately absent, because FR-M18 asks to forward *a* message and a selection of five has no
 * single body (ADR-0011).
 *
 * **The overflow has two labelled groups, because the two have different scopes**: *This
 * conversation* (Pin) is about the thread, and *All messages from this sender* (Move to...) is
 * about everything its sender has ever sent, retrospectively (docs/02 §4.4). A menu that listed
 * them together would let a user move a whole sender thinking they had moved one thread.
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
    onArchiveSelected: () -> Unit,
    pinned: Boolean,
    onPinSelected: () -> Unit,
    muted: Boolean,
    onMuteSelected: () -> Unit,
    moveTargets: List<Category>,
    onMoveSelected: (Category) -> Unit,
    onMarkSelectedUnread: () -> Unit = {},
    contact: ContactTarget? = null,
    onContact: (ContactTarget) -> Unit = {},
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
            IconButton(
                onClick = onArchiveSelected,
                modifier = Modifier.testTag(InboxTestTags.ARCHIVE_SELECTED),
            ) {
                Icon(
                    imageVector = OrganiseIcons.Archive,
                    contentDescription = stringResource(R.string.inbox_archive),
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
            SelectionMenu(
                count,
                pinned,
                onPinSelected,
                muted,
                onMuteSelected,
                onMarkSelectedRead,
                onMarkSelectedUnread,
                moveTargets,
                onMoveSelected,
                contact,
                onContact,
            )
        },
    )
}

/** One entry of the selection menu: its words, its test tag, and what it does. */
@Composable
private fun MenuAction(
    @StringRes label: Int,
    tag: String,
    onClick: () -> Unit,
) {
    DropdownMenuItem(
        text = { Text(stringResource(label)) },
        onClick = onClick,
        modifier = Modifier.testTag(tag),
    )
}

/**
 * Pin / Unpin, Mute / Unmute, Mark read and Mark unread (FR-M10, step 2.35), then -- when some selected row
 * has a sender that can be moved -- the sender's group: a header that says whose messages it moves, and one
 * entry per tab the selection is not already in (FR-S5). The group is absent, not disabled, for a selection
 * of groups: for a group it is "never", not "not yet".
 */
@Composable
private fun SelectionMenu(
    /**
     * How many conversations the menu acts on. It is here so the scope headers can be plurals:
     * both of them used to be fixed singulars, so a user with three rows selected read
     * "This conversation" over a Pin that would pin all three (TC-SEL-05).
     */
    count: Int,
    pinned: Boolean,
    onPin: () -> Unit,
    muted: Boolean,
    onMute: () -> Unit,
    onMarkRead: () -> Unit,
    onMarkUnread: () -> Unit,
    moveTargets: List<Category>,
    onMove: (Category) -> Unit,
    contact: ContactTarget?,
    onContact: (ContactTarget) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    IconButton(
        onClick = { open = true },
        modifier = Modifier.testTag(InboxTestTags.SELECTION_MENU),
    ) {
        Icon(
            imageVector = Icons.Filled.MoreVert,
            contentDescription = stringResource(R.string.inbox_selection_menu),
        )
    }
    DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
        ScopeHeader(pluralStringResource(DesignR.plurals.scope_conversations, count, count))
        MenuAction(if (pinned) R.string.inbox_unpin else R.string.inbox_pin, InboxTestTags.PIN_SELECTED) {
            open = false
            onPin()
        }
        MenuAction(if (muted) R.string.inbox_unmute else R.string.inbox_mute, InboxTestTags.MUTE_SELECTED) {
            open = false
            onMute()
        }
        MenuAction(R.string.inbox_mark_read, InboxTestTags.MARK_SELECTED_READ) {
            open = false
            onMarkRead()
        }
        MenuAction(R.string.inbox_mark_unread, InboxTestTags.MARK_SELECTED_UNREAD) {
            open = false
            onMarkUnread()
        }
        contact?.let { target ->
            ContactItem(target) {
                open = false
                onContact(target)
            }
        }
        MoveGroup(count, moveTargets) { category ->
            open = false
            onMove(category)
        }
    }
}

/** The sender's group: its header and one entry per tab. Nothing at all when nobody can be moved. */
@Composable
private fun MoveGroup(
    count: Int,
    targets: List<Category>,
    onMove: (Category) -> Unit,
) {
    if (targets.isEmpty()) return
    HorizontalDivider()
    ScopeHeader(pluralStringResource(DesignR.plurals.scope_senders, count))
    targets.forEach { category ->
        DropdownMenuItem(
            text = { Text(stringResource(R.string.inbox_move_to_target, stringResource(category.tabNameRes()))) },
            onClick = { onMove(category) },
            modifier = Modifier.testTag(InboxTestTags.moveTarget(category)),
        )
    }
}

/** "Add to contacts" for a number nobody is saved under, "Open contact" for one somebody is (FR-M17). */
@Composable
private fun ContactItem(
    target: ContactTarget,
    onClick: () -> Unit,
) {
    val (label, tag) =
        when (target) {
            is ContactTarget.Unsaved -> R.string.inbox_add_to_contacts to InboxTestTags.ADD_TO_CONTACTS
            is ContactTarget.Saved -> R.string.inbox_open_contact to InboxTestTags.OPEN_CONTACT
        }
    DropdownMenuItem(
        text = { Text(stringResource(label)) },
        onClick = onClick,
        modifier = Modifier.testTag(tag),
    )
}
