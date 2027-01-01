package app.smsorganizer.core.domain

import app.smsorganizer.core.model.Message
import app.smsorganizer.core.model.OutgoingSms
import app.smsorganizer.core.model.SendOutcome
import kotlin.coroutines.cancellation.CancellationException

/**
 * Validate, store, send -- in that order (`02-architecture.md` §4.2), and the
 * order is the point, exactly as it is for [ProcessIncomingSms].
 *
 * **Store first, send second.** The row is what the conversation screen draws,
 * so writing it first means the bubble appears the moment the user presses send
 * rather than when the radio gets round to it. It is also what every later
 * status report needs: `SmsManager` answers per part, and each answer has to
 * find its row by id.
 *
 * What it does *not* do: pick a SIM. [OutgoingSms.subscriptionId] arrives
 * already chosen, or [Message.UNKNOWN_SUBSCRIPTION] to let the platform use its
 * default. The picker and the per-conversation memory of FR-M4 are steps 1.4d
 * and 1.8.
 *
 * @param now the clock, as a function rather than the `Clock` interface
 *   `03-code-structure.md` §3.1 sketches -- the same bargain [ProcessIncomingSms]
 *   makes with `classify`. One caller needs one timestamp; an interface and an
 *   implementation of it would be two types for that. No default, so a test
 *   cannot accidentally depend on the wall clock.
 */
class SendMessage(
    private val messages: MessageRepository,
    private val gateway: SmsGateway,
    private val recipients: RecipientGuard,
    private val now: () -> Long,
) {
    /**
     * Returns the stored row, or null if there was nothing to send.
     *
     * Null rather than an exception, because a blank body or a missing recipient
     * is not a programming error on every path here. The conversation screen
     * (1.4d) keeps its send button disabled, but `HeadlessSmsSendService` (1.4e)
     * is handed its text by whatever app drew the call screen, and an empty
     * quick reply is a thing that app can legitimately produce. For it, "nothing
     * to send" is an outcome to log and stop on, not a crash.
     *
     * The guard is load-bearing and not merely defensive: Android divides an
     * empty body into zero parts, so there would be no part for a status report
     * to arrive about and the row would sit on "sending" for ever. Asserted in
     * `SmsSenderTest`; a handset also rejects the empty list of parts outright,
     * which Robolectric's shadow does not reproduce.
     */
    suspend operator fun invoke(
        address: String,
        body: String,
        subscriptionId: Int = Message.UNKNOWN_SUBSCRIPTION,
    ): Message? =
        when (val attempt = attempt(address, body, subscriptionId)) {
            is SendAttempt.NothingToSend -> null

            // Refused before anything was stored (step 2.19): a screen says so, and nothing is thrown away silently.
            is SendAttempt.BlockedRecipient -> throw RecipientBlockedException()

            is SendAttempt.Handed -> attempt.stored

            // Still thrown: the caller is a receiver or a service that has to log it, the same bargain
            // MarkConversationRead makes.
            is SendAttempt.Refused -> throw attempt.cause
        }

    /**
     * What [invoke] does, **without turning a refusal into an exception**, for the one caller that has to tell two
     * failures apart: [FireScheduledMessage]. A refusal *before* the row is stored throws (nothing exists, nothing was
     * sent); a refusal *after* it is [SendAttempt.Refused], because by then the message is an ordinary outgoing one
     * with a failed bubble and Retry, and the caller must not give it a second (ADR-0024 decision 7).
     */
    suspend fun attempt(
        address: String,
        body: String,
        subscriptionId: Int = Message.UNKNOWN_SUBSCRIPTION,
    ): SendAttempt =
        when {
            address.isBlank() || body.isBlank() -> SendAttempt.NothingToSend

            // At the send boundary, before the row exists (step 2.19, ADR-0047): the composer, the new-message
            // screen, a
            // forward, a notification reply, the call screen's quick reply and a scheduled message's fire all come
            // through here, so none of them can reach a blocked contact.
            !recipients.allows(address) -> SendAttempt.BlockedRecipient

            else -> storeAndSend(address, body, subscriptionId)
        }

    private suspend fun storeAndSend(
        address: String,
        body: String,
        subscriptionId: Int,
    ): SendAttempt {
        val outgoing =
            OutgoingSms(
                // Both unchanged, deliberately: the provider owns the
                // canonical-address table that decides which thread this
                // belongs to, and the body is the user's text.
                address = address,
                body = body,
                createdAt = now(),
                subscriptionId = subscriptionId,
            )
        val stored =
            try {
                messages.insertOutgoing(outgoing)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (
                @Suppress("TooGenericExceptionCaught") failure: Exception,
            ) {
                // Named, so a caller can tell "the words exist nowhere" from a failure after the row (step 2.46).
                throw MessageNotStoredException(failure)
            }

        val refusal = runCatching { gateway.send(stored) }.exceptionOrNull()
        if (refusal != null) {
            // The row is already in the outbox. Left as it is, the bubble would sit on "sending" for ever with no
            // way to try again -- the conversation screen draws Retry from a failed row, so a refused send has to
            // leave one behind.
        }
        return if (refusal == null) {
            SendAttempt.Handed(stored)
        } else {
            SendAttempt.Refused(stored, refusal, recorded = recordRefusal(stored.id, refusal))
        }
    }

    /**
     * A failure to record the refusal is kept with it, not thrown (step 2.47): the row exists, and a caller told
     * otherwise gives the words back to be sent again. The row stays in the outbox, where an hour makes it retryable
     * (ADR-0059).
     */
    private suspend fun recordRefusal(
        messageId: Long,
        refusal: Throwable,
    ): Boolean =
        try {
            messages.recordSendOutcome(messageId, SendOutcome.Failed(SendOutcome.Failed.GENERIC_FAILURE))
            true
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (
            @Suppress("TooGenericExceptionCaught") unrecorded: Exception,
        ) {
            refusal.addSuppressed(unrecorded)
            false
        }
}

/** The insert threw: nothing was stored and nothing sent, so the caller still holds the only copy of the words. */
class MessageNotStoredException(
    cause: Throwable,
) : Exception("the message was not stored", cause)

/** What [SendMessage.attempt] did. */
sealed interface SendAttempt {
    /** A blank address or body: nothing was stored and nothing sent. */
    data object NothingToSend : SendAttempt

    /** The recipient is blocked (step 2.19): nothing was stored and nothing sent. */
    data object BlockedRecipient : SendAttempt

    /** Stored and handed to the radio. */
    data class Handed(
        val stored: Message,
    ) : SendAttempt

    /**
     * Stored, and the radio refused. Where [recorded], the row is marked failed and the bubble offers Retry; where
     * not, it stays in the outbox and Retry comes only after an hour (ADR-0059).
     */
    data class Refused(
        val stored: Message,
        val cause: Throwable,
        val recorded: Boolean = true,
    ) : SendAttempt
}
