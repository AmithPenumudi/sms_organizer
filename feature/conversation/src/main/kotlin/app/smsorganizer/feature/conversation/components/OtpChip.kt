package app.smsorganizer.feature.conversation.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.smsorganizer.core.designsystem.copyToClipboard
import app.smsorganizer.core.model.Message
import app.smsorganizer.core.model.MessageKind
import app.smsorganizer.feature.conversation.ConversationTestTags
import app.smsorganizer.feature.conversation.R
import app.smsorganizer.feature.conversation.isOutgoing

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
    masked: Boolean = false,
    onReveal: () -> Unit = {},
) {
    val description =
        if (masked) {
            stringResource(R.string.conversation_otp_reveal_description)
        } else {
            stringResource(R.string.conversation_otp_copy_description, code)
        }

    Row(
        modifier = modifier.padding(horizontal = 16.dp),
        horizontalArrangement = if (isOutgoing) Arrangement.End else Arrangement.Start,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AssistChip(
            // Masked: the first tap shows the code and copies nothing (FR-S11); the
            // code is not in this composable's text, the description or the node.
            onClick = if (masked) onReveal else onCopy,
            label = {
                Text(
                    if (masked) {
                        stringResource(R.string.conversation_otp_reveal)
                    } else {
                        stringResource(R.string.conversation_otp_chip, code)
                    },
                )
            },
            modifier =
                Modifier
                    .semantics { contentDescription = description }
                    .testTag(ConversationTestTags.otpChip(kind, messageId)),
        )
    }
}

/**
 * The OTP chip of a message, with the copy done here: through the same function
 * the bubble's Copy uses, so it inherits the sensitive flag. While [hidden] the chip
 * hides the code and a tap shows it, which is the whole of FR-S11's "until tapped".
 */
@Composable
internal fun MessageOtpChip(
    message: Message,
    code: String,
    hidden: Boolean,
    onReveal: () -> Unit,
) {
    val context = LocalContext.current
    OtpChip(
        kind = message.kind,
        messageId = message.id,
        code = code,
        isOutgoing = message.isOutgoing,
        masked = hidden,
        onReveal = onReveal,
        onCopy = { copyToClipboard(context = context, text = code, isSensitive = true) },
    )
}
