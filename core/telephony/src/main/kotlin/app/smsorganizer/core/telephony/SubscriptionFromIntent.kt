package app.smsorganizer.core.telephony

import android.content.Intent
import android.telephony.SubscriptionManager
import app.smsorganizer.core.model.Message

/**
 * Which SIM a received-message broadcast arrived on (FR-M4).
 *
 * Two keys, because the documented one arrived in API 22 and the pre-standard
 * key is still what some OEM builds put on these broadcasts. Reading both costs
 * nothing; guessing wrong attributes a message to the wrong SIM.
 *
 * Shared by [IncomingSmsFromIntent] and [MmsWapPushReceiver] since step
 * 1.5c-iii. One place rather than two, because what the extra is called is a
 * fact about Android and not about either kind of message -- and because an OEM
 * quirk learned on one path should not have to be learned again on the other.
 */
internal object SubscriptionFromIntent {
    /** [Message.UNKNOWN_SUBSCRIPTION] when neither key is there, which is what a single-SIM phone sends. */
    fun of(intent: Intent): Int {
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
