package app.smsorganizer.feature.conversation.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import app.smsorganizer.core.model.Message
import app.smsorganizer.core.model.MessageBox
import app.smsorganizer.feature.conversation.R

/**
 * One message (FR-M6): received on the left, ours on the right.
 *
 * TalkBack cannot see which side a bubble is on, so the whole bubble carries one
 * description that says it out loud -- "You: see you at 7, 9:41 am" -- instead
 * of reading three separate pieces of text and leaving the direction to the
 * sighted reader (NFR-7).
 */
@Composable
fun MessageBubble(
    message: Message,
    timeLabel: String,
    isOutgoing: Boolean,
    modifier: Modifier = Modifier,
) {
    val failed = message.box == MessageBox.FAILED
    val sender =
        stringResource(if (isOutgoing) R.string.conversation_sent_by_you else R.string.conversation_received)
    val notSent = stringResource(R.string.conversation_not_sent)
    val description =
        stringResource(
            R.string.conversation_message_description,
            sender,
            message.body,
            if (failed) "$timeLabel, $notSent" else timeLabel,
        )

    Row(
        modifier = modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 2.dp),
        horizontalArrangement = if (isOutgoing) Arrangement.End else Arrangement.Start,
    ) {
        Column(
            modifier =
                Modifier
                    // Never the full width: a bubble that reaches both edges
                    // stops looking like a bubble and the side stops meaning
                    // anything.
                    .widthIn(max = MAX_BUBBLE_WIDTH)
                    .clip(RoundedCornerShape(CORNER))
                    .background(bubbleColour(isOutgoing, failed))
                    .padding(horizontal = 12.dp, vertical = 8.dp)
                    .clearAndSetSemantics { contentDescription = description },
            horizontalAlignment = Alignment.End,
        ) {
            Text(
                text = message.body,
                style = MaterialTheme.typography.bodyLarge,
                color = textColour(isOutgoing, failed),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (failed) {
                    Text(
                        text = notSent,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                Text(
                    text = timeLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = textColour(isOutgoing, failed).copy(alpha = TIME_ALPHA),
                )
            }
        }
    }
}

@Composable
private fun bubbleColour(
    isOutgoing: Boolean,
    failed: Boolean,
) = when {
    // A failed send keeps our side but loses our colour: it has to be findable
    // in a long thread without reading every bubble.
    failed -> MaterialTheme.colorScheme.errorContainer

    isOutgoing -> MaterialTheme.colorScheme.primaryContainer

    else -> MaterialTheme.colorScheme.surfaceVariant
}

@Composable
private fun textColour(
    isOutgoing: Boolean,
    failed: Boolean,
) = when {
    failed -> MaterialTheme.colorScheme.onErrorContainer
    isOutgoing -> MaterialTheme.colorScheme.onPrimaryContainer
    else -> MaterialTheme.colorScheme.onSurfaceVariant
}

private val MAX_BUBBLE_WIDTH = 280.dp
private val CORNER = 16.dp
private const val TIME_ALPHA = 0.7f
