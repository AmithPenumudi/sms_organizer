package app.smsorganizer.feature.conversation.components

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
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
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.smsorganizer.core.designsystem.components.ScopeHeader
import app.smsorganizer.core.designsystem.openInContactsApp
import app.smsorganizer.core.model.ContactTarget
import app.smsorganizer.feature.conversation.ConversationTestTags
import app.smsorganizer.feature.conversation.R
import app.smsorganizer.core.designsystem.R as DesignR

/**
 * Who the thread is with, the way out of it, and what can be done to the sender.
 *
 * Out of `ConversationScreen` and into its own file in step 1.6d, when the
 * overflow below took that file past detekt's count -- the same split the inbox
 * made for the same reason (docs/06 §1.6c): what is left there is the frame the
 * thread is drawn in, and this is its bar. The menu comes with it, because the
 * menu exists for the bar and for nothing else.
 *
 * @param title the resolved name or number, which may be blank: a thread whose
 *   recipients have all been deleted from contacts still has to be openable, and
 *   still has to say something in the bar.
 * @param canBlockSender whether this thread has one sender to block
 *   (`ConversationUiState.canBlockSender`). No menu at all when it does not,
 *   rather than a disabled item: an empty menu is a button that does nothing.
 * @param contactTarget what the contacts app can be asked about this sender, or
 *   null when the answer is nothing (FR-M17, step 1.7c).
 *
 *   **In this menu and not a second one**, and not in a bubble's long-press
 *   menu either. Adding a number is a *sender* action, which is what this
 *   overflow already holds -- Block is the other one -- while the bubble menu
 *   1.7a opened is about one message (Copy, Details) and is where 1.7b's
 *   Forward belongs. An item offering to save the thread's sender from whichever
 *   bubble happened to be long-pressed would be saying so in the wrong place.
 *
 *   It is also why the menu's own condition is now "either action", not just
 *   Block: a thread whose sender cannot be blocked may still be a number worth
 *   saving, and the reverse. The rule stays what 1.6d wrote -- no menu when
 *   there is nothing in it.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ConversationTopBar(
    title: String,
    canBlockSender: Boolean,
    contactTarget: ContactTarget?,
    onBack: () -> Unit,
    onBlockSender: () -> Unit,
    onWhyThisCategory: (() -> Unit)? = null,
    organise: ThreadOrganise? = null,
) {
    val unknownSender = stringResource(R.string.conversation_unknown_sender)

    TopAppBar(
        title = {
            Text(
                text = title.ifBlank { unknownSender },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        },
        navigationIcon = {
            IconButton(
                onClick = onBack,
                modifier = Modifier.testTag(ConversationTestTags.BACK),
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    // The only thing in this bar with no text of its own, so it
                    // carries the description TalkBack reads (TC-UI-03).
                    // AutoMirrored so it points the right way in a
                    // right-to-left locale.
                    contentDescription = stringResource(R.string.conversation_back),
                )
            }
        },
        actions = {
            val hasMenu = canBlockSender || contactTarget != null || onWhyThisCategory != null || organise != null
            if (hasMenu) {
                SenderMenu(
                    canBlockSender = canBlockSender,
                    contactTarget = contactTarget,
                    onBlockSender = onBlockSender,
                    onWhyThisCategory = onWhyThisCategory,
                    organise = organise,
                )
            }
        },
    )
}

/**
 * The overflow, and what this thread can do to its sender: save them as a
 * contact or open the one they have (FR-M17), and Block (FR-M12).
 *
 * The contacts item is **above** Block, which is the order the inbox's own menu
 * uses and for the same reason (docs/06 §1.7): the item that hides every message
 * a sender ever sends goes last, where a mis-tap is least likely to land on it.
 *
 * Either item may be absent. The menu closes before anything is reported, so
 * the thread is not left with an open menu over whatever answers the tap -- a
 * screen the route is about to leave, or another app's.
 */
@Composable
private fun SenderMenu(
    canBlockSender: Boolean,
    contactTarget: ContactTarget?,
    onBlockSender: () -> Unit,
    onWhyThisCategory: (() -> Unit)?,
    organise: ThreadOrganise?,
) {
    var expanded by remember { mutableStateOf(false) }

    IconButton(
        onClick = { expanded = true },
        modifier = Modifier.testTag(ConversationTestTags.MENU),
    ) {
        Icon(
            imageVector = Icons.Filled.MoreVert,
            // No words of its own, so it carries what TalkBack reads (TC-UI-03).
            contentDescription = stringResource(R.string.conversation_menu),
        )
    }

    DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
        // Two scopes, labelled, so that nobody blocks a sender thinking they archived a thread
        // (docs/02 §4.4): the first group is this conversation, the second is its sender.
        organise?.let { ConversationGroup(it, onChosen = { expanded = false }) }
        // The header is drawn when *its own* group has something in it. It used to be drawn
        // when `organise != null` -- the condition for the group above it -- which got it wrong
        // in both directions: a thread with pin and archive but nothing to do to its sender
        // showed "All messages from this sender" over nothing, and a thread with sender items
        // but no organise block showed them with no header at all (TC-UI-17).
        if (canBlockSender || contactTarget != null || onWhyThisCategory != null) {
            ScopeHeader(pluralStringResource(DesignR.plurals.scope_senders, 1))
        }
        onWhyThisCategory?.let { why ->
            DropdownMenuItem(
                text = { Text(stringResource(R.string.conversation_why_category)) },
                onClick = {
                    expanded = false
                    why()
                },
                modifier = Modifier.testTag(ConversationTestTags.WHY_CATEGORY),
            )
        }
        contactTarget?.let { target ->
            ContactMenuItem(target = target, onChosen = { expanded = false })
        }
        if (canBlockSender) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.conversation_block_sender)) },
                onClick = {
                    expanded = false
                    onBlockSender()
                },
                modifier = Modifier.testTag(ConversationTestTags.BLOCK_SENDER),
            )
        }
    }
}

/**
 * The way into the contacts app (FR-M17, TC-CONT-01), in whichever of its two
 * states this sender is in.
 *
 * The `when` settles the words and the tag together, so a test cannot match an
 * item that says one thing and sends the other intent. *Which* state the sender
 * is in was decided in `core:domain` (`contactTargetFor`), because it needs the
 * contacts provider and `SenderParser` and a screen may see neither.
 *
 * The hand-off is done here rather than reported up to the ViewModel, which is
 * this screen's one departure from "state in, events out" (docs/03 §2) and the
 * same one 1.7a made for the clipboard: nothing comes back from another app's
 * screen, there is no failure the user can act on and nothing to persist. What
 * the user sees on returning -- this thread, with a name in the bar -- arrives
 * through the screen's ordinary `Flow`, because the contacts `ContentObserver`
 * in `PhoneLookupContactRepository` cleared the cache that was answering for
 * this number.
 */
@Composable
private fun ContactMenuItem(
    target: ContactTarget,
    onChosen: () -> Unit,
) {
    val context = LocalContext.current
    val (label, tag) =
        when (target) {
            is ContactTarget.Unsaved -> {
                R.string.conversation_add_to_contacts to ConversationTestTags.ADD_TO_CONTACTS
            }

            is ContactTarget.Saved -> {
                R.string.conversation_open_contact to ConversationTestTags.OPEN_CONTACT
            }
        }

    DropdownMenuItem(
        text = { Text(stringResource(label)) },
        onClick = {
            onChosen()
            openInContactsApp(context, target)
        },
        modifier = Modifier.testTag(tag),
    )
}

/** What the thread's overflow can do to the **conversation** (FR-M16, FR-M15), as opposed to its sender. */
data class ThreadOrganise(
    val isPinned: Boolean,
    val onPin: () -> Unit,
    val isMuted: Boolean,
    val onMute: () -> Unit,
    val onArchive: () -> Unit,
)

/** Pin or Unpin, and Archive: the group headed *This conversation*. The menu closes before the action. */
@Composable
private fun ConversationGroup(
    organise: ThreadOrganise,
    onChosen: () -> Unit,
) {
    // A thread acts on exactly one conversation, so the shared plural at 1 -- which keeps the
    // wording in one place rather than in a string of this module's own (step 2.37).
    ScopeHeader(pluralStringResource(DesignR.plurals.scope_conversations, 1, 1))
    DropdownMenuItem(
        text = {
            Text(
                stringResource(if (organise.isPinned) R.string.conversation_unpin else R.string.conversation_pin),
            )
        },
        onClick = {
            onChosen()
            organise.onPin()
        },
        modifier = Modifier.testTag(ConversationTestTags.PIN),
    )
    DropdownMenuItem(
        text = {
            Text(
                stringResource(if (organise.isMuted) R.string.conversation_unmute else R.string.conversation_mute),
            )
        },
        onClick = {
            onChosen()
            organise.onMute()
        },
        modifier = Modifier.testTag(ConversationTestTags.MUTE),
    )
    DropdownMenuItem(
        text = { Text(stringResource(R.string.conversation_archive)) },
        onClick = {
            onChosen()
            organise.onArchive()
        },
        modifier = Modifier.testTag(ConversationTestTags.ARCHIVE),
    )
    HorizontalDivider()
}
