package app.smsorganizer.feature.conversation.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.smsorganizer.core.model.MessageKind
import app.smsorganizer.feature.conversation.ConversationTestTags
import app.smsorganizer.feature.conversation.R

/**
 * The one-time code of a message, with a button that copies it (FR-S4,
 * TC-OTPUI-01): under the bubble it came in, on the side the bubble is on.
 *
 * The code is shown, because the user is usually about to type it and a chip that
 * said only "Copy" would make them copy to find out what they copied. The copy
 * itself is the caller's (`onCopy`): it needs a `Context` and the one function that
 * marks a clip sensitive, and this stays a function of its inputs.
 *
 * Its description says what the button does, with the code, so TalkBack reads
 * "Copy code 482913" and not "482913, button".
 */
@Composable
internal fun OtpChip(
    kind: MessageKind,
    messageId: Long,
    code: String,
    isOutgoing: Boolean,
    onCopy: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val description = stringResource(R.string.conversation_otp_copy_description, code)

    Row(
        modifier = modifier.padding(horizontal = 16.dp),
        horizontalArrangement = if (isOutgoing) Arrangement.End else Arrangement.Start,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AssistChip(
            onClick = onCopy,
            label = { Text(stringResource(R.string.conversation_otp_chip, code)) },
            modifier =
                Modifier
                    .semantics { contentDescription = description }
                    .testTag(ConversationTestTags.otpChip(kind, messageId)),
        )
    }
}
