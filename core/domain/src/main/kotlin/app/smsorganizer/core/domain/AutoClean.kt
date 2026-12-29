package app.smsorganizer.core.domain

import app.smsorganizer.core.classifier.SenderParser
import app.smsorganizer.core.model.AutoCleanSettings
import app.smsorganizer.core.model.Category
import app.smsorganizer.core.model.Classification
import app.smsorganizer.core.model.Message
import app.smsorganizer.core.model.MessageBox
import app.smsorganizer.core.model.MessageKind
import app.smsorganizer.core.model.MessageRef
import app.smsorganizer.core.model.Reason
import app.smsorganizer.core.model.ref
import kotlinx.coroutines.flow.first
import java.util.concurrent.TimeUnit

/**
 * FR-S8, auto-clean (step 2.3c, ADR-0021): deletes old one-time codes, old
 * promotions and (step 2.17) old messages in the Blocked folder, and **nothing else**.
 * It deletes the user's messages from the provider with no undo, so what it may touch is the narrowest set that
 * still does the job,
 * and the user is shown its size before it starts.
 *
 * **One selection, two callers.** [preview] (what the confirmation dialog shows) and
 * [run] (what the worker does) both call the same [select], so the count the user
 * agreed to and the messages deleted cannot disagree; a test fails if they do.
 *
 * **In the Blocked folder age alone decides**: read or unread, any kind, from a contact, pinned, sent or
 * undated. The protections below are deliberately absent there, because every one of them exists to protect a
 * message the user might still want, and blocking is the user saying they do not.
 *
 * Every one of these must hold for a message **outside Blocked** to be selected (ADR-0021):
 * - **received** and **read**: our own messages and unread ones are never touched;
 * - **a known date, after zero and before the cutoff**: a row with no date is
 *   "1970", and an unknown date is never old;
 * - **not from a saved contact**, and **not in a pinned conversation** (FR-M16, step 2.5a): a
 *   pin says "keep this", and a read that cannot say whether a thread is pinned fails the run;
 * - **labelled**, and then, for OTPs, a Transactional label holding a code whose body
 *   is only a code; for promotions, a Promotional label with no code, **not the user's
 *   own filing** (`USER_OVERRIDE`) and no amount, account or transaction word.
 *
 * At most [CAP_PER_RUN] of each kind per run: a clock years ahead or a lying provider
 * does bounded damage in a day, and the rest goes tomorrow. Deletes go through
 * [DeleteMessages], so labels go with them (ADR-0019).
 */
@Suppress("LongParameterList")
class AutoClean(
    private val messages: MessageRepository,
    private val labels: LabelRepository,
    private val contacts: ContactRepository,
    private val pins: ConversationMetaRepository,
    private val delete: DeleteMessages,
    private val defaultSmsApp: DefaultSmsAppRepository,
    private val blockedSenders: BlockedSenderRepository,
    private val now: () -> Long,
) {
    /** The messages each switch would delete, before the per-run cap. */
    data class Selection(
        val otps: List<MessageRef>,
        val promotions: List<MessageRef>,
        /** Old messages in the Blocked folder, of any kind (step 2.17). Never also in the two above. */
        val blocked: List<MessageRef> = emptyList(),
    )

    /** How many messages each switch selects, for the confirmation (what [run] would do, uncapped). */
    data class Count(
        val otps: Int,
        val promotions: Int,
        val blocked: Int = 0,
    ) {
        val total: Int get() = otps + promotions + blocked
    }

    /** Why a run did not start. */
    enum class Refusal {
        NOT_SMS_APP,

        /** Without it "not from a saved contact" does not fail, it inverts: every friend is a stranger. */
        NO_CONTACTS_ACCESS,
    }

    /** What a run deleted, or why it did not start. */
    data class Result(
        val otps: Int,
        val promotions: Int,
        val refused: Refusal? = null,
        val blocked: Int = 0,
    )

    /** What blocking a sender would hand to auto-clean (step 2.29): [now] at the next runs, [later] as they age. */
    data class BlockImpact(
        val now: Int,
        val later: Int,
        val days: Int,
    )

    /** What blocking [address] would get deleted, or null when nothing would be. Deletes nothing. */
    suspend fun blockImpact(
        address: String,
        settings: AutoCleanSettings,
    ): BlockImpact? {
        val rules = Rules(settings.coerced(), now())
        // The run's own conditions, not a stand-in for them: a switch on, the count seen, and not refused.
        val days =
            rules.settings.blockedDays?.takeIf { rules.settings.blockedCountSeen && refusal() == null }
                ?: return null

        val before = blockedSenders.observeBlocked().first()
        val after = before + SenderParser.blockKey(address)
        val moving =
            messages
                .observeConversations()
                .first()
                .filter { it.blockedBy(before).isEmpty() && it.blockedBy(after).isNotEmpty() }
        var goNow = 0
        var goLater = 0
        for (conversation in moving) {
            val (old, newer) =
                messages
                    .observeMessages(conversation.threadId)
                    .first()
                    .filter { it.box == MessageBox.INBOX || it.box == MessageBox.SENT }
                    .partition(rules::isOldInBlocked)
            goNow += old.size
            goLater += newer.size
        }
        return BlockImpact(goNow, goLater, days).takeIf { goNow + goLater > 0 }
    }

    /** What the confirmation shows: the count [select] gives, and deleting nothing. */
    suspend fun preview(settings: AutoCleanSettings): Count {
        val selection = select(settings)
        return Count(selection.otps.size, selection.promotions.size, selection.blocked.size)
    }

    /** Deletes what [select] gives, at most [CAP_PER_RUN] of each kind. Throws on a refused read or delete. */
    suspend fun run(settings: AutoCleanSettings): Result {
        refusal()?.let { return Result(0, 0, it) }
        val selection = select(settings)
        val otps = selection.otps.take(CAP_PER_RUN)
        val promotions = selection.promotions.take(CAP_PER_RUN)
        // Not before the user has seen a count that included the folder.
        val blocked = if (settings.blockedCountSeen) selection.blocked.take(CAP_PER_RUN) else emptyList()
        for (batch in (otps + promotions + blocked).chunked(BATCH)) delete(batch)
        return Result(otps.size, promotions.size, blocked = blocked.size)
    }

    /**
     * Preconditions only, since either can go after being asked: `DeleteMessages` checks what a delete
     * removed, and `isSaved` throws (step 2.16).
     */
    private fun refusal(): Refusal? =
        when {
            // ADR-0021: "It runs only as the SMS role holder."
            !defaultSmsApp.isDefaultSmsApp() -> Refusal.NOT_SMS_APP

            !contacts.canReadContacts() -> Refusal.NO_CONTACTS_ACCESS

            else -> null
        }

    /** The one selection (see the class comment). */
    suspend fun select(requested: AutoCleanSettings): Selection {
        // Here and not only in the callers: this is the one place the settings become a
        // cutoff, so no caller can ask for "older than zero days" (ADR-0021).
        val rules = Rules(requested.coerced(), now())
        if (!rules.settings.anyEnabled) return Selection(emptyList(), emptyList())
        // [preview] comes through here: a count made without contacts would include friends.
        if (!contacts.canReadContacts()) throw SecurityException("contacts access is not granted")

        val otps = mutableListOf<MessageRef>()
        val promotions = mutableListOf<MessageRef>()
        val blocked = mutableListOf<MessageRef>()
        val blockedThreads = blockedThreads()
        val savedContacts = mutableMapOf<String, Boolean>()
        for (kind in MessageKind.entries) {
            forEachPage(kind) { page ->
                // The Blocked folder first, by age alone: none of the protections below apply there.
                val (inBlocked, rest) = page.partition { it.threadId in blockedThreads }
                blocked += inBlocked.filter(rules::isOldInBlocked).map { it.ref }
                // Cheap, provider-side facts first, so the label query is asked about few.
                val candidates = rest.filter(rules::isReceivedReadAndOld)
                val verdicts =
                    if (candidates.isEmpty()) {
                        emptyMap()
                    } else {
                        labels.classificationsOf(
                            candidates.map { it.ref },
                        )
                    }
                // Labelled, and not from a saved contact (looked up once per address).
                val labelled = candidates.filter { it.ref in verdicts }
                val pinned =
                    if (labelled.isEmpty()) {
                        emptySet()
                    } else {
                        pins.pinnedAmong(
                            labelled.map { it.threadId }.distinct(),
                        )
                    }
                val kept = labelled.filterNot { it.threadId in pinned }
                val strangers =
                    kept.filterNot { savedContacts.getOrPut(it.address) { contacts.isSaved(it.address) } }
                for (message in strangers) {
                    val verdict = verdicts.getValue(message.ref)
                    if (rules.isExpendableOtp(message, verdict)) {
                        otps += message.ref
                    } else if (rules.isExpendablePromotion(message, verdict)) {
                        promotions += message.ref
                    }
                }
            }
        }
        return Selection(otps, promotions, blocked)
    }

    /** The threads the Blocked folder shows, by the folder's own rule ([blockedBy]). */
    private suspend fun blockedThreads(): Set<Long> {
        val keys = blockedSenders.observeBlocked().first()
        if (keys.isEmpty()) return emptySet()
        return messages
            .observeConversations()
            .first()
            .filter { it.blockedBy(keys).isNotEmpty() }
            .map { it.threadId }
            .toSet()
    }

    /** Walks one table by `_id`, a page at a time; the cursor must advance or the run fails. */
    private suspend fun forEachPage(
        kind: MessageKind,
        action: suspend (List<Message>) -> Unit,
    ) {
        var after = 0L
        do {
            val page = messages.page(kind, after, PAGE)
            if (page.isNotEmpty()) {
                check(page.last().id > after) { "auto-clean's cursor did not advance" }
                after = page.last().id
                action(page)
            }
        } while (page.isNotEmpty())
    }

    /** The cutoffs for [settings] at [clock], and the per-message rules that use them. */
    private class Rules(
        val settings: AutoCleanSettings,
        clock: Long,
    ) {
        private val otpCutoff = clock - TimeUnit.DAYS.toMillis(settings.otpDays.toLong())
        private val promoCutoff = clock - TimeUnit.DAYS.toMillis(settings.promoDays.toLong())

        /** The more recent of the cutoffs in use: anything not older than that is nobody's. */
        private val newestCutoff =
            maxOf(
                if (settings.otpEnabled) otpCutoff else Long.MIN_VALUE,
                if (settings.promoEnabled) promoCutoff else Long.MIN_VALUE,
            )

        private val blockedCutoff = settings.blockedDays?.let { clock - TimeUnit.DAYS.toMillis(it.toLong()) }

        /**
         * Received or sent, and older than the age in use **or with no date at all**. The second is deliberate
         * (ADR for step 2.17): an unknown age is never old outside Blocked, and goes inside it.
         */
        fun isOldInBlocked(message: Message) =
            blockedCutoff != null &&
                (message.box == MessageBox.INBOX || message.box == MessageBox.SENT) &&
                (message.timestamp <= 0 || message.timestamp < blockedCutoff)

        fun isReceivedReadAndOld(message: Message) =
            message.box == MessageBox.INBOX && message.isRead && message.timestamp > 0 &&
                message.timestamp < newestCutoff

        fun isExpendableOtp(
            message: Message,
            verdict: Classification,
        ) = settings.otpEnabled &&
            message.timestamp < otpCutoff &&
            verdict.otp != null &&
            verdict.category == Category.TRANSACTIONAL &&
            isOnlyAOneTimeCode(message.body)

        fun isExpendablePromotion(
            message: Message,
            verdict: Classification,
        ) = settings.promoEnabled &&
            message.timestamp < promoCutoff &&
            verdict.category == Category.PROMOTIONAL &&
            verdict.otp == null &&
            verdict.reason != Reason.USER_OVERRIDE &&
            !holdsARecord(message.body)
    }

    companion object {
        /** Per kind and per run (ADR-0021). */
        const val CAP_PER_RUN = 1_000
        const val PAGE = 500
        private const val BATCH = 500
    }
}
