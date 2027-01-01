package app.smsorganizer.feature.conversation.components

import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.smsorganizer.core.model.Attachment
import app.smsorganizer.core.model.DeliveryStatus
import app.smsorganizer.core.model.Message
import app.smsorganizer.core.model.MessageBox
import app.smsorganizer.core.model.MessageKind
import app.smsorganizer.feature.conversation.ConversationTestTags
import app.smsorganizer.feature.conversation.R
import app.smsorganizer.feature.conversation.WaitingState
import coil3.compose.AsyncImage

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
 * An MMS brings its pictures with it (step 1.5a's `Message.attachments`). They
 * are drawn above the text, because the text is a caption when there is one at
 * all, and they are part of the one description too: `clearAndSetSemantics`
 * wipes the image's own, and an image MMS normally has no text, so without that
 * the bubble would read out as a name, a comma and a time.
 *
 * Two things about the bubble's own `Modifier` chain are load-bearing and read
 * as arbitrary otherwise. It is never the **full width**: a bubble that reaches
 * both edges stops looking like a bubble and the side stops meaning anything.
 * And the click comes **after** the clip and the background, so the ripple that
 * answers a long press stays inside the bubble's corners and over its colour.
 *
 * @param simLabel which SIM carried this message, or null on a phone with no
 *   choice of SIM, where saying "SIM 1" on every bubble would be noise (FR-M4).
 * @param onRetry sends a failed message again (step 1.4c's `RetrySend`). Only
 *   reachable from a bubble that failed.
 * @param waitingState what to say about a message the carrier has announced and
 *   nothing has fetched, or null for a message whose bytes are here
 *   (step 1.5d-ii). A waiting bubble has no picture and no words of its own, so
 *   this *replaces* the content rather than decorating it.
 * @param onDownload asks for a waiting message, or asks again ([DownloadButton]).
 *   Inside the bubble, unlike the Retry, which is why the one description is
 *   cleared on an inner column rather than on the bubble: a control has to stay
 *   reachable as a node of its own, and "Download" beside a bubble wraps.
 * @param senderName who sent this message, in a thread where that is not
 *   obvious -- a group (`ConversationDetail.senderNames`). Null in a one-to-one
 *   thread, and never set on our own messages, which are "You".
 * @param onTap opens the menu of what can be done to this message -- copy its
 *   text, see its details, forward it (steps 1.7a, 1.7b) -- or, while a
 *   selection is live, adds this message to it.
 * @param onLongPress starts a selection (step 1.7d).
 * @param isSelected whether this message is one of the selected ones, which
 *   a screen reader reads off this bubble (step 1.7d).
 *
 *   Step 1.7a wired a tap and a long press to the same thing, because a long
 *   press alone is **invisible to a screen reader** unless something declares
 *   it and a bubble had no other action for a tap to compete with. It also said
 *   what would happen here: "when 1.7d brings selection mode the long press
 *   starts a selection and the tap keeps the menu". Both click labels are still
 *   set, and they now say different things, because the two gestures now do
 *   different things -- which is the whole of what TalkBack has to convey.
 */
@Composable
fun MessageBubble(
    message: Message,
    timeLabel: String,
    isOutgoing: Boolean,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
    simLabel: String? = null,
    senderName: String? = null,
    waitingState: WaitingState? = null,
    onDownload: () -> Unit = {},
    onTap: () -> Unit = {},
    onLongPress: () -> Unit = {},
    isSelected: Boolean = false,
    /** Still "sending" long after any answer would have come (step 2.33). */
    isStalled: Boolean = false,
) {
    val actions = stringResource(R.string.conversation_actions)
    val failed = message.box == MessageBox.FAILED
    val status = statusLabel(message, isOutgoing, isStalled)
    val waitingLabel = waitingState?.let { waitingLabel(it, message.waiting?.sizeBytes) }
    val description =
        bubbleDescription(
            message = message,
            senderName = senderName,
            isOutgoing = isOutgoing,
            timeLabel = timeLabel,
            status = status,
            simLabel = simLabel,
            waitingLabel = waitingLabel,
        )

    Row(
        modifier = modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 2.dp),
        horizontalArrangement = if (isOutgoing) Arrangement.End else Arrangement.Start,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Text messages only: Retry reads the SMS table by id, and a picture message's id names another row there.
        if ((failed || isStalled) && message.kind == MessageKind.SMS) {
            RetryButton(messageId = message.id, onRetry = onRetry)
        }

        Column(
            modifier =
                Modifier
                    .widthIn(max = MAX_BUBBLE_WIDTH)
                    .clip(RoundedCornerShape(CORNER))
                    .background(bubbleColour(isOutgoing, failed))
                    .combinedClickable(
                        onClickLabel = actions,
                        onLongClickLabel = stringResource(R.string.conversation_select),
                        onLongClick = onLongPress,
                        onClick = onTap,
                    )
                    // On the bubble and not on the row that tints it: this is
                    // the node a screen reader focuses, and "selected" belongs
                    // where the gesture is (step 1.7d).
                    .semantics { selected = isSelected }
                    .testTag(ConversationTestTags.actions(message.kind, message.id))
                    .padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalAlignment = Alignment.End,
        ) {
            BubbleContent(
                message = message,
                description = description,
                senderName = senderName,
                isOutgoing = isOutgoing,
                failed = failed,
                timeLabel = timeLabel,
                status = status,
                simLabel = simLabel,
                waitingLabel = waitingLabel,
                waitingState = waitingState,
            )

            waitingState?.let { state ->
                DownloadButton(state = state, messageId = message.id, onDownload = onDownload)
            }
        }
    }
}

/**
 * Sending a failed message again (step 1.4c's `RetrySend`).
 *
 * Its own composable since step 1.7a, when the long-press affordance took
 * [MessageBubble] past detekt's method length. It is the piece that comes out
 * cleanly: it sits *beside* the bubble rather than inside it, and deliberately
 * outside the one description TalkBack reads -- a control is not a piece of the
 * message and has to stay reachable as a node of its own.
 */
@Composable
private fun RetryButton(
    messageId: Long,
    onRetry: () -> Unit,
) {
    IconButton(
        onClick = onRetry,
        modifier = Modifier.testTag(ConversationTestTags.retry(messageId)),
    ) {
        Icon(
            imageVector = Icons.Filled.Refresh,
            contentDescription = stringResource(R.string.conversation_retry),
            tint = MaterialTheme.colorScheme.error,
        )
    }
}

/**
 * What is inside the bubble, top to bottom: who sent it in a group, what came
 * with it, what they wrote, and the line of state underneath -- all of it under
 * the one description TalkBack reads.
 *
 * The clearing is here rather than on the bubble because the bubble also holds
 * [DownloadButton], which has to stay reachable as a node of its own: a control
 * inside a `clearAndSetSemantics` subtree disappears from the tree a screen
 * reader walks.
 */
@Composable
private fun BubbleContent(
    message: Message,
    description: String,
    senderName: String?,
    isOutgoing: Boolean,
    failed: Boolean,
    timeLabel: String,
    status: String?,
    simLabel: String?,
    waitingLabel: String?,
    waitingState: WaitingState?,
) = Column(
    modifier = Modifier.clearAndSetSemantics { contentDescription = description },
    horizontalAlignment = Alignment.End,
) {
    val textColour = textColour(isOutgoing, failed)

    senderName?.let { name ->
        Text(
            text = name,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.Bold,
            // The bubble's own text colour, not `primary`: this line is as
            // readable as the message and needs no second contrast pairing to
            // hold against NFR-7's 4.5:1.
            color = textColour,
            modifier = Modifier.align(Alignment.Start),
        )
    }

    if (waitingLabel != null) {
        Text(
            text = waitingLabel,
            style = MaterialTheme.typography.bodyLarge,
            // A failed fetch is drawn in `error` for the reason a failed send
            // is: findable in a long thread without reading every bubble. An
            // expired message is not an error, it is a fact.
            color = if (waitingState == WaitingState.FAILED) MaterialTheme.colorScheme.error else textColour,
            modifier = Modifier.align(Alignment.Start),
        )
    } else {
        Attachments(attachments = message.attachments, textColour = textColour)

        // Only when there is text. An image MMS with no caption would otherwise
        // get an empty line between the picture and the time.
        if (message.body.isNotBlank()) {
            Text(
                text = message.body,
                style = MaterialTheme.typography.bodyLarge,
                color = textColour,
                // The text leans the way the bubble does. The column is set to
                // End for the footer, and a bubble is normally exactly as wide
                // as its text, so this never showed before -- but a picture
                // makes the bubble wider than its caption, and a caption pushed
                // to the right edge of a *received* bubble reads as somebody
                // else's message.
                modifier = Modifier.align(if (isOutgoing) Alignment.End else Alignment.Start),
            )
        }
    }

    BubbleFooter(
        simLabel = simLabel,
        status = status,
        statusColour = statusColour(message, isOutgoing, failed),
        timeLabel = timeLabel,
        secondaryColour = textColour.copy(alpha = TIME_ALPHA),
    )
}

/**
 * The whole message as one line of speech, which is what TalkBack reads: who
 * sent it, what is in it, and what became of it.
 *
 * One description rather than four nodes, because the thing a screen reader
 * cannot see is which *side* the bubble is on -- see [MessageBubble].
 */
@Composable
private fun bubbleDescription(
    message: Message,
    senderName: String?,
    isOutgoing: Boolean,
    timeLabel: String,
    status: String?,
    simLabel: String?,
    waitingLabel: String?,
): String {
    val sender =
        senderName
            ?: stringResource(if (isOutgoing) R.string.conversation_sent_by_you else R.string.conversation_received)
    val spokenSim = simLabel?.let { stringResource(R.string.conversation_sim_spoken, it) }

    return stringResource(
        R.string.conversation_message_description,
        sender,
        // The picture first and the text after it, in the order they are drawn.
        // Either may be missing: an image MMS usually has no text, and an SMS
        // has no attachments.
        // A waiting message has neither a picture nor words, so its line is
        // the whole of what there is to read out -- and it is what the user
        // most needs to hear: that there is something here and it has not
        // arrived (step 1.5d-ii).
        waitingLabel
            ?: listOfNotNull(attachmentLabel(message.attachments), message.body.ifBlank { null })
                .joinToString(", "),
        // Time first, then what became of it, then which SIM: the order a
        // person would say it in, and every part optional.
        listOfNotNull(timeLabel, status, spokenSim).joinToString(", "),
    )
}

/**
 * What an MMS brought with it: pictures drawn, everything else named.
 *
 * Each image comes from its own `content://mms/part/{id}`, which is the only
 * way into the bytes -- the `_data` path beside it is inside the messaging
 * provider's private storage (docs/04 §2). Video and audio are named instead:
 * phase 1 has nothing to play them with, and a bubble that drew nothing at all
 * would look like a message that failed to load.
 *
 * No content description on the image: the bubble around it carries one for the
 * whole message, which is what TalkBack reads.
 */
@Composable
private fun ColumnScope.Attachments(
    attachments: List<Attachment>,
    textColour: Color,
) {
    attachments.forEach { attachment ->
        val tag = Modifier.testTag(ConversationTestTags.attachment(attachment.uri))
        if (attachment.isImage) {
            AsyncImage(
                model = attachment.uri,
                contentDescription = null,
                // Fit, not Crop: a photo of a document or a screenshot is the
                // whole point of the message, and cropping one to a tidy
                // rectangle hides the half the sender meant.
                contentScale = ContentScale.Fit,
                // Bounded, not stretched: the bubble's own 280 dp caps the
                // width and this caps the height, and `Fit` sizes the picture
                // inside both. Stretching it to the full width instead would
                // letterbox a portrait photo -- which is most of them -- with
                // bands of bubble either side.
                modifier =
                    tag
                        .heightIn(max = MAX_IMAGE_HEIGHT)
                        .clip(RoundedCornerShape(IMAGE_CORNER)),
            )
        } else {
            Text(
                text = pluralStringResource(R.plurals.conversation_attachment_files, 1, 1),
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
                color = textColour,
                modifier = tag.align(Alignment.Start),
            )
        }
    }
}

/**
 * The attachments in a word, for TalkBack, or null when there are none.
 *
 * Counted rather than listed: "Photo, Photo, Photo" is not how anybody would
 * say it. Mixed kinds fall to the general word, because "2 photos" would be a
 * lie about a message holding a photo and a video.
 */
@Composable
private fun attachmentLabel(attachments: List<Attachment>): String? =
    when {
        attachments.isEmpty() -> {
            null
        }

        attachments.all { it.isImage } -> {
            pluralStringResource(
                R.plurals.conversation_attachment_photos,
                attachments.size,
                attachments.size,
            )
        }

        else -> {
            pluralStringResource(
                R.plurals.conversation_attachment_files,
                attachments.size,
                attachments.size,
            )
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
 * provider's `status` column on an incoming row means nothing. A draft was never
 * sent at all, and without its word it is drawn exactly like one that was. `PENDING` is
 * also silence -- the service centre is still trying, which is not news and
 * would flicker through on its way to one of the other two.
 */
@Composable
private fun statusLabel(
    message: Message,
    isOutgoing: Boolean,
    isStalled: Boolean,
): String? =
    when {
        !isOutgoing -> {
            null
        }

        message.box == MessageBox.DRAFT -> {
            stringResource(R.string.conversation_draft)
        }

        message.box == MessageBox.FAILED -> {
            stringResource(R.string.conversation_not_sent)
        }

        isStalled -> {
            stringResource(R.string.conversation_send_unconfirmed)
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

private val MAX_BUBBLE_WIDTH = 280.dp
private val CORNER = 16.dp

/**
 * How tall a picture may be before it is scaled down.
 *
 * An MMS photo is often portrait, and at full height one of them fills the
 * screen and buries the conversation around it. 240 dp leaves the bubble under
 * it and the one before it visible on the shortest phone this app supports.
 */
private val MAX_IMAGE_HEIGHT = 240.dp
private val IMAGE_CORNER = 12.dp
