package app.smsorganizer.core.domain

import app.smsorganizer.core.model.AutoCleanSettings
import app.smsorganizer.core.model.Category
import app.smsorganizer.core.model.Classification
import app.smsorganizer.core.model.Message
import app.smsorganizer.core.model.MessageBox
import app.smsorganizer.core.model.MessageKind
import app.smsorganizer.core.model.MessageRef
import app.smsorganizer.core.model.Reason
import app.smsorganizer.core.model.ref
import java.util.concurrent.TimeUnit

/**
 * FR-S8, auto-clean (step 2.3c, ADR-0021): deletes old one-time codes and old
 * promotions, and **nothing else**. It deletes the user's messages from the provider
 * with no undo, so what it may touch is the narrowest set that still does the job,
 * and the user is shown its size before it starts.
 *
 * **One selection, two callers.** [preview] (what the confirmation dialog shows) and
 * [run] (what the worker does) both call the same [select], so the count the user
 * agreed to and the messages deleted cannot disagree; a test fails if they do.
 *
 * Every one of these must hold for a message to be selected (ADR-0021):
 * - **received** and **read**: our own messages and unread ones are never touched;
 * - **a known date, after zero and before the cutoff**: a row with no date is
 *   "1970", and an unknown date is never old;
 * - **not from a saved contact**;
 * - **labelled**, and then, for OTPs, a Transactional label holding a code whose body
 *   is only a code; for promotions, a Promotional label with no code, **not the user's
 *   own filing** (`USER_OVERRIDE`) and no amount, account or transaction word.
 *
 * At most [CAP_PER_RUN] of each kind per run: a clock years ahead or a lying provider
 * does bounded damage in a day, and the rest goes tomorrow. Deletes go through
 * [DeleteMessages], so labels go with them (ADR-0019).
 */
class AutoClean(
    private val messages: MessageRepository,
    private val labels: LabelRepository,
    private val contacts: ContactRepository,
    private val delete: DeleteMessages,
    private val now: () -> Long,
) {
    /** The messages each switch would delete, before the per-run cap. */
    data class Selection(
        val otps: List<MessageRef>,
        val promotions: List<MessageRef>,
    )

    /** How many messages each switch selects, for the confirmation (what [run] would do, uncapped). */
    data class Count(
        val otps: Int,
        val promotions: Int,
    ) {
        val total: Int get() = otps + promotions
    }

    /** What a run deleted. */
    data class Result(
        val otps: Int,
        val promotions: Int,
    )

    /** What the confirmation shows: the count [select] gives, and deleting nothing. */
    suspend fun preview(settings: AutoCleanSettings): Count {
        val selection = select(settings)
        return Count(selection.otps.size, selection.promotions.size)
    }

    /** Deletes what [select] gives, at most [CAP_PER_RUN] of each kind. Throws on a refused read or delete. */
    suspend fun run(settings: AutoCleanSettings): Result {
        val selection = select(settings)
        val otps = selection.otps.take(CAP_PER_RUN)
        val promotions = selection.promotions.take(CAP_PER_RUN)
        for (batch in (otps + promotions).chunked(BATCH)) delete(batch)
        return Result(otps.size, promotions.size)
    }

    /** The one selection (see the class comment). */
    suspend fun select(requested: AutoCleanSettings): Selection {
        // Here and not only in the callers: this is the one place the settings become a
        // cutoff, so no caller can ask for "older than zero days" (ADR-0021).
        val settings = requested.coerced()
        if (!settings.anyEnabled) return Selection(emptyList(), emptyList())

        val clock = now()
        val otpCutoff = clock - TimeUnit.DAYS.toMillis(settings.otpDays.toLong())
        val promoCutoff = clock - TimeUnit.DAYS.toMillis(settings.promoDays.toLong())
        val oldest =
            maxOf(
                otpCutoff.takeIf { settings.otpEnabled } ?: Long.MIN_VALUE,
                promoCutoff.takeIf { settings.promoEnabled } ?: Long.MIN_VALUE,
            )
        val savedContacts = mutableMapOf<String, Boolean>()
        val otps = mutableListOf<MessageRef>()
        val promotions = mutableListOf<MessageRef>()

        for (kind in MessageKind.entries) {
            var after = 0L
            while (true) {
                val page = messages.page(kind, after, PAGE)
                if (page.isEmpty()) break
                check(page.last().id > after) { "auto-clean's cursor did not advance" }
                after = page.last().id

                // Cheap, provider-side facts first, so the label query is asked about few.
                val candidates = page.filter { it.isReceivedReadAndOlderThan(oldest) }
                if (candidates.isEmpty()) continue
                val verdicts = labels.classificationsOf(candidates.map { it.ref })
                for (message in candidates) {
                    val verdict = verdicts[message.ref] ?: continue
                    if (savedContacts.getOrPut(message.address) { contacts.lookup(message.address) != null }) continue
                    when {
                        settings.otpEnabled && message.timestamp < otpCutoff && verdict.isExpendableOtp(message) -> {
                            otps +=
                                message.ref
                        }

                        settings.promoEnabled && message.timestamp < promoCutoff &&
                            verdict.isExpendablePromotion(message) -> {
                            promotions += message.ref
                        }
                    }
                }
            }
        }
        return Selection(otps, promotions)
    }

    private fun Message.isReceivedReadAndOlderThan(cutoff: Long) =
        box == MessageBox.INBOX && isRead && timestamp > 0 && timestamp < cutoff

    private fun Classification.isExpendableOtp(message: Message) =
        otp != null && category == Category.TRANSACTIONAL && isOnlyAOneTimeCode(message.body)

    private fun Classification.isExpendablePromotion(message: Message) =
        category == Category.PROMOTIONAL && otp == null && reason != Reason.USER_OVERRIDE && !holdsARecord(message.body)

    companion object {
        /** Per kind and per run (ADR-0021). */
        const val CAP_PER_RUN = 1_000
        const val PAGE = 500
        private const val BATCH = 500
    }
}
