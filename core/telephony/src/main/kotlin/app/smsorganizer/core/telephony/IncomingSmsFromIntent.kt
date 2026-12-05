package app.smsorganizer.core.telephony

import android.content.Intent
import android.provider.Telephony
import android.telephony.SubscriptionManager
import app.smsorganizer.core.model.IncomingSms
import app.smsorganizer.core.model.Message

/**
 * Turns an `SMS_DELIVER` broadcast into one [IncomingSms] (`02-architecture.md`
 * §4.1).
 *
 * This is where a multipart message stops being several things. The platform
 * hands over one `SmsMessage` per part, already in order, and everything below
 * this point is specified against a single body -- the provider row, the
 * classifier, the notification. Joining here rather than later means nothing
 * downstream has to know an SMS can arrive in pieces.
 *
 * `receivedAt` is passed in rather than read from the clock here, so a test can
 * say when "now" was.
 */
internal object IncomingSmsFromIntent {
    fun parse(
        intent: Intent,
        receivedAt: Long,
    ): IncomingSms? {
        val parts = Telephony.Sms.Intents.getMessagesFromIntent(intent)
        // Null or empty means the broadcast carried nothing we can store. A row
        // with an empty body would be a blank line in the user's inbox, which is
        // worse than dropping a broadcast that said nothing.
        val first = parts?.firstOrNull() ?: return null

        return IncomingSms(
            address = first.displayOriginatingAddress.orEmpty(),
            // `displayMessageBody` rather than `messageBody`: it is the one that
            // strips an email gateway's header, which is what the user should
            // see and what the classifier is specified against.
            body = parts.joinToString(separator = "") { part -> part.displayMessageBody.orEmpty() },
            // The first part's, not the last: one message gets one timestamp,
            // and the inbox is sorted on it. Taking the last part's would push a
            // long message past a short one that was sent after it.
            sentAt = first.timestampMillis,
            receivedAt = receivedAt,
            subscriptionId = subscriptionId(intent),
        )
    }

    /**
     * Which SIM took the message (FR-M4).
     *
     * Two keys, because the documented one arrived in API 22 and the
     * pre-standard key is still what some OEM builds put on this broadcast.
     * Reading both costs nothing; guessing wrong attributes a message to the
     * wrong SIM.
     */
    private fun subscriptionId(intent: Intent): Int {
        val modern =
            intent.getIntExtra(
                SubscriptionManager.EXTRA_SUBSCRIPTION_INDEX,
                Message.UNKNOWN_SUBSCRIPTION,
            )
        if (modern != Message.UNKNOWN_SUBSCRIPTION) return modern

        return intent.getIntExtra(LEGACY_SUBSCRIPTION_EXTRA, Message.UNKNOWN_SUBSCRIPTION)
    }

    /** What this extra was called before `SubscriptionManager` named it. */
    private const val LEGACY_SUBSCRIPTION_EXTRA = "subscription"
}
