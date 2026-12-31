package app.smsorganizer.feature.conversation

import app.smsorganizer.core.model.DeliveryStatus
import app.smsorganizer.core.model.Message
import app.smsorganizer.core.model.MessageBox
import app.smsorganizer.core.model.Sim
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

/**
 * What a message's details screen has to say about one message (FR-M20,
 * TC-DET-01, step 1.7a).
 *
 * Values and not words, the way [ConversationItem.Day] is a date and not a
 * label: every "unknown" and "no delivery report" below is a string resource and
 * belongs to the screen (docs/03 §4). What this type decides is the harder half
 * -- *which* fact goes on which line, and which of them is missing -- and it is
 * a pure function of the message and the SIM list so that the interesting cases
 * are tests rather than screenshots.
 *
 * @param address the sender as it arrived, which for an Indian inbox is usually
 *   a DLT header (`AX-HDFCBK-T`) and not a number. FR-M20 asks for it unresolved
 *   even where the conversation is titled with a contact's name: a message from
 *   a brand the user has saved as "HDFC" is worth being able to check.
 * @param sentAt when the message was sent, or null when nothing says. For a
 *   received message this is the provider's `date_sent` -- the sender's
 *   network's claim -- and for one this phone sent it is `date`, the moment the
 *   row was written, because `date_sent` is a claim about somebody else's
 *   message and this app deliberately writes none (docs/04 §2).
 * @param receivedAt when this phone received it, or null for a message this
 *   phone sent, which it never received. The provider's `date`.
 * @param sim which SIM carried the message.
 * @param delivery what came back about its arrival. Always
 *   [DeliveryStatus.NONE] for a received message: a delivery report is a thing
 *   the *sender* asks for, the `status` column on an incoming row means nothing
 *   (docs/04 §2), and "No delivery report" is the true answer for it rather
 *   than a hole in the screen.
 */
internal data class MessageDetails(
    val address: String,
    val sentAt: Long?,
    val receivedAt: Long?,
    val sim: DetailsSim,
    val delivery: DeliveryStatus,
    /** Never sent: the screen says so where the time it was sent would be. */
    val isDraft: Boolean = false,
)

/**
 * Which SIM carried a message, in the four states the provider and the phone
 * between them can produce (FR-M4, FR-M20).
 *
 * Four and not two, because the two that look like absences are different
 * absences and a user can act on one of them. A `sub_id` the phone no longer
 * has is a SIM that has been taken out -- the message is as readable as ever and
 * nothing is wrong. No `sub_id` at all is a row nobody recorded a SIM on, which
 * is every row on a single-SIM phone (`sub_id` is -1 there, docs/04 §2) and
 * every row written before 1.4d. Saying "not in this phone" for either of the
 * other two would be inventing a SIM that never existed.
 */
internal sealed interface DetailsSim {
    /** A SIM that is in the phone, which is the ordinary answer. */
    data class Carried(
        val sim: Sim,
    ) : DetailsSim

    /** No `sub_id` on the row: nothing recorded which SIM it was. */
    data object NotRecorded : DetailsSim

    /**
     * A `sub_id` is on the row and no SIM in the phone answers to it: the SIM
     * has been taken out or swapped since.
     */
    data object Gone : DetailsSim

    /**
     * A `sub_id` is on the row and the phone would not say what SIMs it has --
     * `READ_PHONE_STATE` refused, which `SimRepository` reports as an empty
     * list and never as an error. Distinct from [Gone] because the SIM may well
     * be in the phone; what is missing is permission to ask.
     */
    data object Unknown : DetailsSim
}

/**
 * The details of one message, from the message and the SIMs the phone has.
 *
 * @param sims every SIM the phone reports, which is `ConversationUiState.sims`
 *   -- the list the composer's picker and the bubble's badge are already drawn
 *   from, so a SIM cannot be named one thing in a badge and another here.
 */
internal fun messageDetails(
    message: Message,
    sims: List<Sim>,
): MessageDetails {
    val outgoing = message.isOutgoing
    return MessageDetails(
        address = message.address,
        sentAt =
            when {
                // A draft's `date` is when it was saved, and saying "Sent" beside it would be untrue.
                message.box == MessageBox.DRAFT -> null

                outgoing -> message.timestamp

                else -> message.sentAt
            },
        receivedAt = if (outgoing) null else message.timestamp,
        sim = detailsSim(message.subscriptionId, sims),
        // The guard the bubble's own status line makes (`statusLabel`), made
        // again here because this screen is reached without going through that
        // one. A received row's `status` is whatever the writer of the row left
        // in it, and reading it would put "Delivered" under a message nobody on
        // this phone sent.
        delivery = if (outgoing) message.delivery else DeliveryStatus.NONE,
        isDraft = message.box == MessageBox.DRAFT,
    )
}

private fun detailsSim(
    subscriptionId: Int,
    sims: List<Sim>,
): DetailsSim =
    when {
        subscriptionId == Message.UNKNOWN_SUBSCRIPTION -> {
            DetailsSim.NotRecorded
        }

        sims.isEmpty() -> {
            DetailsSim.Unknown
        }

        else -> {
            sims
                .firstOrNull { it.subscriptionId == subscriptionId }
                ?.let(DetailsSim::Carried)
                ?: DetailsSim.Gone
        }
    }

/**
 * A timestamp as the exact moment it is, which is what FR-M20 asks for: the day
 * and the time to the second.
 *
 * Medium rather than short on both halves, for two different reasons. The date
 * is medium so that the month is a word, which is [dayDate]'s reason -- a
 * details screen is read precisely because something about a message is in
 * doubt, and "12/11/26" is read in a different order in different countries.
 * The time is medium because that is the shortest localised form that carries
 * **seconds**, and seconds are the difference between this screen and the time
 * already in the bubble above it.
 */
internal fun detailTime(
    timestamp: Long,
    zone: ZoneId = ZoneId.systemDefault(),
    locale: Locale = Locale.getDefault(),
): String =
    DateTimeFormatter
        .ofLocalizedDateTime(FormatStyle.MEDIUM)
        .withLocale(locale)
        .format(Instant.ofEpochMilli(timestamp).atZone(zone))
