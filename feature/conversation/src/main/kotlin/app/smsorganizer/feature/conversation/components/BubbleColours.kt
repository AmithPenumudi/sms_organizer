package app.smsorganizer.feature.conversation.components

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import app.smsorganizer.core.model.DeliveryStatus
import app.smsorganizer.core.model.Message

/*
 * What colour a bubble and the words in it are drawn in.
 *
 * Their own file since step 1.7a, when `MessageBubble.kt` reached detekt's
 * eleven functions. The split is not arbitrary: these four are a palette --
 * every one of them is a `when` over the two facts that decide a bubble's
 * colours and nothing else -- while everything left in that file draws
 * something. They are `internal` rather than private for that reason alone, and
 * nothing outside `components` uses them.
 */

/**
 * A failed send and a failed delivery are both drawn in `error`, and they are
 * different things: the first never left the phone, the second did and did not
 * arrive. Both are worth finding in a long thread without reading every bubble.
 */
@Composable
internal fun statusColour(
    message: Message,
    isOutgoing: Boolean,
    failed: Boolean,
) = when {
    failed || message.delivery == DeliveryStatus.NOT_DELIVERED -> MaterialTheme.colorScheme.error
    else -> textColour(isOutgoing, failed).copy(alpha = TIME_ALPHA)
}

@Composable
internal fun bubbleColour(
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
internal fun textColour(
    isOutgoing: Boolean,
    failed: Boolean,
) = when {
    failed -> MaterialTheme.colorScheme.onErrorContainer
    isOutgoing -> MaterialTheme.colorScheme.onPrimaryContainer
    else -> MaterialTheme.colorScheme.onSurfaceVariant
}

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
internal const val TIME_ALPHA = 0.9f
