package app.smsorganizer.core.telephony

import app.smsorganizer.core.domain.FireScheduledMessage
import app.smsorganizer.core.domain.RearmScheduledMessages
import kotlinx.coroutines.CoroutineScope

/**
 * How the scheduled-send receivers reach the object graph, by the inversion [SmsStatusHost] explains: Android builds a
 * manifest receiver itself, this module may depend on `core:model` and `core:domain` and nothing else, so it declares
 * what it needs and `:app` implements it (step 2.6, ADR-0024).
 */
interface ScheduledSendHost {
    val fireScheduledMessage: FireScheduledMessage

    val rearmScheduledMessages: RearmScheduledMessages

    /** A scope that outlives one broadcast: the send runs on it, inside `goAsync()`. */
    val applicationScope: CoroutineScope
}
