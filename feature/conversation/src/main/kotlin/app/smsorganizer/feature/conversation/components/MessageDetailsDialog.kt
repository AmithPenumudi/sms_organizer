package app.smsorganizer.feature.conversation.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.smsorganizer.core.designsystem.components.simLabel
import app.smsorganizer.core.model.DeliveryStatus
import app.smsorganizer.feature.conversation.ConversationTestTags
import app.smsorganizer.feature.conversation.DetailsSim
import app.smsorganizer.feature.conversation.MessageDetails
import app.smsorganizer.feature.conversation.R
import app.smsorganizer.feature.conversation.detailTime
import java.time.ZoneId

/**
 * What is known about one message (FR-M20, TC-DET-01, step 1.7a).
 *
 * A dialog rather than a bottom sheet: it is five lines of text with one way
 * out, it is read and dismissed rather than acted on, and a `ModalBottomSheet`
 * would bring an experimental API and a swipe gesture for nothing.
 *
 * **Its body scrolls**, which is not `AlertDialog`'s own doing and was found by
 * looking at the baseline: at font scale 2.0 five labelled rows do not fit in
 * the height a dialog is allowed on a short phone, and without the scroll the
 * last two -- the SIM and the delivery status -- were simply cut off with
 * nothing to say so (NFR-7, TC-UI-06).
 *
 * **Every line has words**, which is the whole of TC-DET-01: a message with no
 * delivery report says so, a time nothing recorded says "unknown", and a SIM
 * nobody noted says that rather than leaving the row blank. A details screen
 * exists to answer a question, and a blank answers nothing while looking like a
 * bug.
 *
 * The sender address is shown in full, unresolved, because that is what FR-M20
 * asks for -- and showing one on screen is the feature. **Logging** one is what
 * CLAUDE.md forbids, and nothing in this file logs.
 */
@Composable
internal fun MessageDetailsDialog(
    details: MessageDetails,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    zone: ZoneId = ZoneId.systemDefault(),
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = modifier.testTag(ConversationTestTags.DETAILS),
        title = { Text(stringResource(R.string.conversation_details_title)) },
        confirmButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.testTag(ConversationTestTags.DETAILS_CLOSE),
            ) {
                Text(stringResource(R.string.conversation_details_close))
            }
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                DetailRow(
                    label = stringResource(R.string.conversation_details_from),
                    value = details.address.ifBlank { stringResource(R.string.conversation_details_unknown) },
                )
                DetailRow(
                    label = stringResource(R.string.conversation_details_sent),
                    value =
                        if (details.isDraft) {
                            stringResource(R.string.conversation_not_sent)
                        } else {
                            details.sentAt.asTime(zone)
                        },
                )
                // Drawn even for a message this phone sent, where it reads
                // "unknown": FR-M20 names both times, and a row that comes and
                // goes with the direction of the message makes the screen a
                // different shape for every bubble.
                DetailRow(
                    label = stringResource(R.string.conversation_details_received),
                    value = details.receivedAt.asTime(zone),
                )
                DetailRow(
                    label = stringResource(R.string.conversation_details_sim),
                    value = details.sim.words(),
                )
                DetailRow(
                    label = stringResource(R.string.conversation_details_delivery),
                    value = details.delivery.words(),
                )
            }
        },
    )
}

/**
 * One fact: what it is called, and what it says.
 *
 * Stacked rather than side by side, because at font scale 2.0 a label and a
 * localised date-time do not share a line inside a dialog, and a `Row` would
 * break the time itself in half -- the lesson `BubbleFooter` learned at the
 * same font scale (NFR-7).
 */
@Composable
private fun DetailRow(
    label: String,
    value: String,
) {
    Column {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}

/** A time, or the word for a column that said nothing (TC-DET-01). */
@Composable
private fun Long?.asTime(zone: ZoneId): String =
    this?.let { detailTime(it, zone) } ?: stringResource(R.string.conversation_details_unknown)

@Composable
private fun DetailsSim.words(): String =
    when (this) {
        is DetailsSim.Carried -> simLabel(sim)
        DetailsSim.NotRecorded -> stringResource(R.string.conversation_details_sim_not_recorded)
        DetailsSim.Gone -> stringResource(R.string.conversation_details_sim_gone)
        DetailsSim.Unknown -> stringResource(R.string.conversation_details_unknown)
    }

/**
 * What came back about the message's arrival, in words.
 *
 * [DeliveryStatus.NONE] is the common case and the one TC-DET-01 is about: most
 * messages never had a delivery report asked for, and most carriers return none
 * when one was. That is not an error and not a blank -- it is "No delivery
 * report", which is a complete answer to the question the screen was opened to
 * ask.
 */
@Composable
private fun DeliveryStatus.words(): String =
    when (this) {
        DeliveryStatus.NONE -> stringResource(R.string.conversation_details_no_report)
        DeliveryStatus.PENDING -> stringResource(R.string.conversation_details_delivery_pending)
        DeliveryStatus.DELIVERED -> stringResource(R.string.conversation_delivered)
        DeliveryStatus.NOT_DELIVERED -> stringResource(R.string.conversation_not_delivered)
    }
