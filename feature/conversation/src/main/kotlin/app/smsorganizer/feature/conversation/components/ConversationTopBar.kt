package app.smsorganizer.feature.conversation.components

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import app.smsorganizer.feature.conversation.ConversationTestTags
import app.smsorganizer.feature.conversation.R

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
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ConversationTopBar(
    title: String,
    canBlockSender: Boolean,
    onBack: () -> Unit,
    onBlockSender: () -> Unit,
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
            if (canBlockSender) {
                SenderMenu(onBlockSender = onBlockSender)
            }
        },
    )
}

/**
 * The overflow, and the one thing in it: Block (FR-M12).
 *
 * The menu closes before the block is reported, so the thread is not left with
 * an open menu over a screen the route is about to leave.
 */
@Composable
private fun SenderMenu(onBlockSender: () -> Unit) {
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
