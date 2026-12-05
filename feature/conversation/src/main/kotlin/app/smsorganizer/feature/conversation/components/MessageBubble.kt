package app.smsorganizer.feature.conversation.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import app.smsorganizer.core.model.DeliveryStatus
import app.smsorganizer.core.model.Message
import app.smsorganizer.core.model.MessageBox
import app.smsorganizer.feature.conversation.ConversationTestTags
import app.smsorganizer.feature.conversation.R

/**
 * One message (FR-M6): received on the left, ours on the right.
 *
 * TalkBack cannot see which side a bubble is on, so the whole bubble carries one
 * description that says it out loud -- "You: see you at 7, 9:41 am, delivered,
 * on Jio" -- instead of reading four separate pieces of text and leaving the
 * direction to the sighted reader (NFR-7). The Retry is deliberately *outside*
 * that description: it is a control rather than a piece of the message, and it
 * has to stay reachable as its own node.
 *
 * @param simLabel which SIM carried this message, or null on a phone with no
 *   choice of SIM, where saying "SIM 1" on every bubble would be noise (FR-M4).
 * @param onRetry sends a failed message again (step 1.4c's `RetrySend`). Only
 *   reachable from a bubble that failed.
 */
@Composable
fun MessageBubble(
    message: Message,
    timeLabel: String,
    isOutgoing: Boolean,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
    simLabel: String? = null,
) {
    val failed = message.box == MessageBox.FAILED
    val status = statusLabel(message, isOutgoing)
    val sender =
        stringResource(if (isOutgoing) R.string.conversation_sent_by_you else R.string.conversation_received)
    val spokenSim = simLabel?.let { stringResource(R.string.conversation_sim_spoken, it) }
    val description =
        stringResource(
            R.string.conversation_message_description,
            sender,
            message.body,
            // Time first, then what became of it, then which SIM: the order a
            // person would say it in, and every part optional.
            listOfNotNull(timeLabel, status, spokenSim).joinToString(", "),
        )

    Row(
        modifier = modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 2.dp),
        horizontalArrangement = if (isOutgoing) Arrangement.End else Arrangement.Start,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (failed) {
            IconButton(
                onClick = onRetry,
                modifier = Modifier.testTag(ConversationTestTags.retry(message.id)),
            ) {
                Icon(
                    imageVector = Icons.Filled.Refresh,
                    contentDescription = stringResource(R.string.conversation_retry),
                    tint = MaterialTheme.colorScheme.error,
                )
            }
        }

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
            BubbleFooter(
                simLabel = simLabel,
                status = status,
                statusColour = statusColour(message, isOutgoing, failed),
                timeLabel = timeLabel,
                secondaryColour = textColour(isOutgoing, failed).copy(alpha = TIME_ALPHA),
            )
        }
    }
}

/**
 * The line under the message: which SIM carried it, what became of it, and
 * when -- each part optional.
 *
 * Flowing rather than a Row, because at font scale 2.0 the three no longer fit
 * on one line inside a bubble of bounded width, and a Row breaks the time
 * itself in half ("12:32 P / M"). This wraps whole words instead (NFR-7).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BubbleFooter(
    simLabel: String?,
    status: String?,
    statusColour: Color,
    timeLabel: String,
    secondaryColour: Color,
) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        simLabel?.let { label ->
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = secondaryColour,
            )
        }
        status?.let { label ->
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = statusColour,
            )
        }
        Text(
            text = timeLabel,
            style = MaterialTheme.typography.labelSmall,
            color = secondaryColour,
        )
    }
}

/**
 * What became of this message, in a word, or null when there is nothing to say.
 *
 * Only ever on our own messages: a received message has no send state, and the
 * provider's `status` column on an incoming row means nothing. `PENDING` is
 * also silence -- the service centre is still trying, which is not news and
 * would flicker through on its way to one of the other two.
 */
@Composable
private fun statusLabel(
    message: Message,
    isOutgoing: Boolean,
): String? =
    when {
        !isOutgoing -> {
            null
        }

        message.box == MessageBox.FAILED -> {
            stringResource(R.string.conversation_not_sent)
        }

        message.box == MessageBox.OUTBOX || message.box == MessageBox.QUEUED -> {
            stringResource(R.string.conversation_sending)
        }

        message.delivery == DeliveryStatus.DELIVERED -> {
            stringResource(R.string.conversation_delivered)
        }

        message.delivery == DeliveryStatus.NOT_DELIVERED -> {
            stringResource(R.string.conversation_not_delivered)
        }

        else -> {
            null
        }
    }

/**
 * A failed send and a failed delivery are both drawn in `error`, and they are
 * different things: the first never left the phone, the second did and did not
 * arrive. Both are worth finding in a long thread without reading every bubble.
 */
@Composable
private fun statusColour(
    message: Message,
    isOutgoing: Boolean,
    failed: Boolean,
) = when {
    failed || message.delivery == DeliveryStatus.NOT_DELIVERED -> MaterialTheme.colorScheme.error
    else -> textColour(isOutgoing, failed).copy(alpha = TIME_ALPHA)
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

/**
 * How far the secondary line in a bubble -- the SIM, the state and the time --
 * fades against the bubble's own text.
 *
 * 0.9, not the 0.7 step 1.2c used. The labels are `labelSmall`, which is 11sp
 * and therefore body text as far as NFR-7's 4.5:1 is concerned, and at 0.7 the
 * worst pairing (a received bubble, `onSurfaceVariant` on `surfaceVariant`) was
 * **3.54:1 in light and 3.57:1 in dark** -- a contrast failure that was already
 * there on the timestamp and that this step's SIM badge would have joined. At
 * 0.9 the worst of the six pairings is 4.77:1 (docs/07 §3.12), and the line is
 * still visibly secondary to the message.
 */
private const val TIME_ALPHA = 0.9f
