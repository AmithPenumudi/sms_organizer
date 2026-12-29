package app.smsorganizer.feature.conversation.components

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import app.smsorganizer.feature.conversation.ConversationTestTags
import app.smsorganizer.feature.conversation.R

/**
 * Why a block was refused (step 2.19, ADR-0047): a message is scheduled to this person and has not gone. The user can
 * delete it from the Scheduled list or let it send, and then block. Nothing was blocked; the screen stays.
 */
@Composable
fun BlockRefusedDialog(onDismiss: () -> Unit) {
    AlertDialog(
        modifier = Modifier.testTag(ConversationTestTags.BLOCK_REFUSED),
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.conversation_block_refused_title)) },
        text = { Text(stringResource(R.string.conversation_block_refused_body)) },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.conversation_block_refused_ok)) }
        },
    )
}
