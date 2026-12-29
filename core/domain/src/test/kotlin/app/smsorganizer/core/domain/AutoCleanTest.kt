package app.smsorganizer.core.domain

import app.smsorganizer.core.classifier.SenderParser
import app.smsorganizer.core.model.AutoCleanSettings
import app.smsorganizer.core.model.Category
import app.smsorganizer.core.model.Classification
import app.smsorganizer.core.model.Contact
import app.smsorganizer.core.model.Conversation
import app.smsorganizer.core.model.Message
import app.smsorganizer.core.model.MessageBox
import app.smsorganizer.core.model.MessageKind
import app.smsorganizer.core.model.MessageLabel
import app.smsorganizer.core.model.MessageRef
import app.smsorganizer.core.model.Reason
import app.smsorganizer.core.testing.FakeBlockedSenderRepository
import app.smsorganizer.core.testing.FakeContactRepository
import app.smsorganizer.core.testing.FakeConversationMetaRepository
import app.smsorganizer.core.testing.FakeLabelRepository
import app.smsorganizer.core.testing.FakeMessageRepository
import app.smsorganizer.core.testing.forgetNothing
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import java.util.concurrent.TimeUnit

/**
 * Auto-clean (FR-S8, step 2.3c, ADR-0021). It deletes the user's messages with no
 * undo, so every guard is tested in **both directions**: the message that should go
 * goes, and the same message with exactly one thing changed stays. Every row is
 * synthetic (CLAUDE.md).
 */
class AutoCleanTest {
    private val messages = FakeMessageRepository()
    private val labels = FakeLabelRepository()
    private val saved = mutableMapOf<String, Contact>()
    private val contacts = FakeContactRepository(saved)
    private val pins = FakeConversationMetaRepository()
    private val delete = DeleteMessages(messages, forgetNothing(messages))
    private var holdsRole = true
    private val role =
        object : DefaultSmsAppRepository {
            override fun isDefaultSmsApp() = holdsRole

            override fun observeIsDefaultSmsApp() = flowOf(holdsRole)

            override fun isSmsRoleAvailable() = true
        }
    private val blockList = FakeBlockedSenderRepository()
    private val clean = AutoClean(messages, labels, contacts, pins, delete, role, blockList) { NOW }

    private val otpsOn = AutoCleanSettings(otpEnabled = true, otpDays = 7)
    private val promosOn = AutoCleanSettings(promoEnabled = true, promoDays = 30)
    private val bothOn = AutoCleanSettings(otpEnabled = true, otpDays = 7, promoEnabled = true, promoDays = 30)

    // ---- the OTP switch ----

    @Test
    fun `an old, read, received, bare code from a stranger is selected`() =
        runTest {
            code(1)

            assertThat(selected(otpsOn).otps).containsExactly(ref(1))
        }

    @Test
    fun `a code that is too new is kept, and exactly at the cutoff is kept`() =
        runTest {
            code(1, ageDays = 6.9)
            code(2, ageMillis = DAY * 7) // exactly N days: not older than N
            code(3, ageMillis = DAY * 7 + 1)

            assertThat(selected(otpsOn).otps).containsExactly(ref(3))
        }

    @Test
    fun `an unread code is kept`() =
        runTest {
            code(1, isRead = false)
            code(2)

            assertThat(selected(otpsOn).otps).containsExactly(ref(2))
        }

    @Test
    fun `a code we sent is kept`() =
        runTest {
            code(1, box = MessageBox.SENT)
            code(2)

            assertThat(selected(otpsOn).otps).containsExactly(ref(2))
        }

    /** A row with no date reads as 1970: an unknown date is never old. */
    @Test
    fun `a message with no date is kept`() =
        runTest {
            code(1, timestamp = 0)
            code(2, timestamp = -5)
            code(3)

            assertThat(selected(otpsOn).otps).containsExactly(ref(3))
        }

    @Test
    fun `a code from a saved contact is kept`() =
        runTest {
            saved["+919876500000"] = Contact("Sakura")
            code(1, address = "+919876500000")
            code(2)

            assertThat(selected(otpsOn).otps).containsExactly(ref(2))
        }

    @Test
    fun `an unlabelled code is kept`() =
        runTest {
            add(1, "482913 is your OTP", ageDays = 30.0)
            code(2)

            assertThat(selected(otpsOn).otps).containsExactly(ref(2))
        }

    /** "Has an OTP" is not "is only a code": the debit alert with a code is the only record of the debit. */
    @Test
    fun `a code that arrives with an amount, an account or a transaction word is kept`() =
        runTest {
            code(1, body = "OTP 482913 for txn of Rs 1500")
            code(2, body = "Your OTP is 123456 and your a/c XX1234 was debited Rs 5,000")
            code(3, body = "482913 is your OTP, balance 500")
            code(4)

            assertThat(selected(otpsOn).otps).containsExactly(ref(4))
        }

    @Test
    fun `only a transactional label counts, in both directions`() =
        runTest {
            code(1, category = Category.PERSONAL)
            code(2, category = Category.PROMOTIONAL)
            code(3, category = Category.TRANSACTIONAL)

            assertThat(selected(otpsOn).otps).containsExactly(ref(3))
        }

    @Test
    fun `a label with no code is kept even if the body looks like one`() =
        runTest {
            code(1, otp = null)
            code(2)

            assertThat(selected(otpsOn).otps).containsExactly(ref(2))
        }

    // ---- the promotions switch ----

    @Test
    fun `an old, read, received promotion from a stranger is selected`() =
        runTest {
            promo(1)

            assertThat(selected(promosOn).promotions).containsExactly(ref(1))
        }

    /** The one decision the coordinator reversed: filing is not consent to deletion. */
    @Test
    fun `a sender the user moved to Promotions is never cleaned`() =
        runTest {
            promo(1, reason = Reason.USER_OVERRIDE)
            promo(2)

            assertThat(selected(promosOn).promotions).containsExactly(ref(2))
        }

    @Test
    fun `a promotion that holds an amount, an account or a transaction word is kept`() =
        runTest {
            promo(1, body = "Pre-approved loan of Rs.5,00,000. Apply now")
            promo(2, body = "Your card ****1234 offer")
            promo(3, body = "Your bill payment is due")
            promo(4)

            assertThat(selected(promosOn).promotions).containsExactly(ref(4))
        }

    @Test
    fun `a promotion with a code is kept`() =
        runTest {
            promo(1, otp = "482913")
            promo(2)

            assertThat(selected(promosOn).promotions).containsExactly(ref(2))
        }

    /** The worst inversion: personal and transactional messages are never promotions. */
    @Test
    fun `personal and transactional messages are never selected by either switch`() =
        runTest {
            add(1, "Dinner at 7?", category = Category.PERSONAL, ageDays = 400.0)
            add(2, "Your order has shipped", category = Category.TRANSACTIONAL, ageDays = 400.0)
            add(3, "Rs 500 debited from a/c XX1234", category = Category.TRANSACTIONAL, ageDays = 400.0)
            promo(4)

            val selection = selected(bothOn)

            assertThat(selection.otps).isEmpty()
            assertThat(selection.promotions).containsExactly(ref(4))
        }

    @Test
    fun `a promotion that is too new, unread, sent, unsaved-date or from a contact is kept`() =
        runTest {
            promo(1, ageDays = 29.0)
            promo(2, isRead = false)
            promo(3, box = MessageBox.SENT)
            promo(4, timestamp = 0)
            saved["AX-SHOP-P"] = Contact("My shop")
            promo(5, address = "AX-SHOP-P")
            promo(6, address = "AX-OTHER-P")

            assertThat(selected(promosOn).promotions).containsExactly(ref(6))
        }

    @Test
    fun `an mms promotion is selected by its own table's id`() =
        runTest {
            promo(5, kind = MessageKind.MMS)
            promo(5, kind = MessageKind.SMS, category = Category.PERSONAL)

            assertThat(selected(promosOn).promotions).containsExactly(MessageRef(5, MessageKind.MMS))
        }

    // ---- the switches are independent ----

    @Test
    fun `with both switches off nothing is selected, however much is eligible`() =
        runTest {
            code(1)
            promo(2)

            val selection = selected(AutoCleanSettings())

            assertThat(selection.otps).isEmpty()
            assertThat(selection.promotions).isEmpty()
        }

    @Test
    fun `the OTP switch alone leaves promotions, and the promotions switch alone leaves codes`() =
        runTest {
            // Older than either N, so that only the switch can be what keeps one.
            code(1, ageDays = 90.0)
            promo(2, ageDays = 90.0)

            assertThat(selected(otpsOn).promotions).isEmpty()
            assertThat(selected(otpsOn).otps).containsExactly(ref(1))
            assertThat(selected(promosOn).otps).isEmpty()
            assertThat(selected(promosOn).promotions).containsExactly(ref(2))
        }

    /**
     * The boundary of **each** switch's own N, with both on and the Ns different: the
     * shared pre-filter uses the more recent cutoff, so only here does the per-switch
     * comparison decide.
     */
    @Test
    fun `a message exactly at its own switch's cutoff is kept, one millisecond older goes`() =
        runTest {
            code(1, ageMillis = DAY * 7)
            code(2, ageMillis = DAY * 7 + 1)
            promo(3, ageMillis = DAY * 30)
            promo(4, ageMillis = DAY * 30 + 1)

            val selection = selected(bothOn)

            assertThat(selection.otps).containsExactly(ref(2))
            assertThat(selection.promotions).containsExactly(ref(4))
        }

    @Test
    fun `each switch has its own N`() =
        runTest {
            code(1, ageDays = 10.0)
            promo(2, ageDays = 10.0)
            val settings = AutoCleanSettings(otpEnabled = true, otpDays = 7, promoEnabled = true, promoDays = 30)

            val selection = selected(settings)

            assertThat(selection.otps).containsExactly(ref(1))
            assertThat(selection.promotions).isEmpty()
        }

    /** A stored 0 must not mean "older than now". */
    @Test
    fun `an N below its minimum is lifted to it`() =
        runTest {
            code(1, ageDays = 0.5)
            code(2, ageDays = 1.5)
            promo(3, ageDays = 3.0)
            promo(4, ageDays = 8.0)
            val settings = AutoCleanSettings(otpEnabled = true, otpDays = 0, promoEnabled = true, promoDays = 1)

            val selection = selected(settings)

            assertThat(selection.otps).containsExactly(ref(2))
            assertThat(selection.promotions).containsExactly(ref(4))
        }

    // ---- the preview is the run ----

    @Test
    fun `the preview counts exactly what the run then deletes`() =
        runTest {
            for (id in 1L..5L) code(id)
            for (id in 6L..13L) promo(id)
            code(20, isRead = false)
            promo(21, ageDays = 3.0)

            val preview = clean.preview(bothOn)
            val result = clean.run(bothOn)

            assertThat(preview).isEqualTo(AutoClean.Count(otps = 5, promotions = 8))
            assertThat(result).isEqualTo(AutoClean.Result(otps = 5, promotions = 8))
            assertThat(messages.deletedMessages.flatten().map { it.id }).containsExactlyElementsIn((1L..13L).toList())
        }

    @Test
    fun `a preview deletes nothing`() =
        runTest {
            code(1)
            promo(2)

            clean.preview(bothOn)

            assertThat(messages.deletedMessages).isEmpty()
        }

    @Test
    fun `a run deletes at most the cap of each kind, and the preview still says how many there are`() =
        runTest {
            for (id in 1L..1_200L) code(id)
            for (id in 2_001L..3_200L) promo(id)

            val preview = clean.preview(bothOn)
            val result = clean.run(bothOn)

            assertThat(preview).isEqualTo(AutoClean.Count(1_200, 1_200))
            assertThat(result).isEqualTo(AutoClean.Result(AutoClean.CAP_PER_RUN, AutoClean.CAP_PER_RUN))
            assertThat(messages.deletedMessages.flatten()).hasSize(2 * AutoClean.CAP_PER_RUN)
            assertThat(messages.deletedMessages.map { it.size }.max()).isAtMost(500)
        }

    @Test
    fun `a run with nothing to delete asks the provider to delete nothing`() =
        runTest {
            promo(1, ageDays = 3.0)

            assertThat(clean.run(bothOn)).isEqualTo(AutoClean.Result(0, 0))
            assertThat(messages.deletedMessages).isEmpty()
        }

    @Test
    fun `an unreadable label store deletes nothing and says so`() =
        runTest {
            code(1)
            labels.readFailure = IllegalStateException("not opened")

            val failure = runCatching { clean.run(bothOn) }.exceptionOrNull()

            assertThat(failure).isInstanceOf(IllegalStateException::class.java)
            assertThat(messages.deletedMessages).isEmpty()
        }

    @Test
    fun `a provider that refuses the delete is an error, not a count`() =
        runTest {
            code(1)
            messages.messageWriteFailure = SecurityException("not the default SMS app")

            val failure = runCatching { clean.run(bothOn) }.exceptionOrNull()

            assertThat(failure).isInstanceOf(SecurityException::class.java)
        }

    /** ADR-0021: "It runs only as the SMS role holder." */
    @Test
    fun `without the SMS role a run deletes nothing`() =
        runTest {
            code(1)
            holdsRole = false

            val result = clean.run(bothOn)

            assertThat(messages.deletedMessages).isEmpty()
            assertThat(result).isEqualTo(AutoClean.Result(0, 0, AutoClean.Refusal.NOT_SMS_APP))
        }

    /** Without contacts access every friend looks like a stranger, so nothing runs (step 2.16). */
    @Test
    fun `without contacts access a run deletes nothing`() =
        runTest {
            code(1)
            contacts.permitted = false
            contacts.answers = false

            val result = clean.run(bothOn)

            assertThat(messages.deletedMessages).isEmpty()
            assertThat(result.refused).isEqualTo(AutoClean.Refusal.NO_CONTACTS_ACCESS)
        }

    /** The permission check said yes and the lookup is refused: the role can go mid-run, and so can this. */
    @Test
    fun `a lookup refused after the check fails the run and deletes nothing`() =
        runTest {
            code(1)
            contacts.answers = false

            val failure = runCatching { clean.run(bothOn) }.exceptionOrNull()

            assertThat(failure).isInstanceOf(SecurityException::class.java)
            assertThat(messages.deletedMessages).isEmpty()
        }

    @Test
    fun `without contacts access there is no count to confirm`() =
        runTest {
            code(1)
            contacts.permitted = false

            val failure = runCatching { clean.preview(bothOn) }.exceptionOrNull()

            assertThat(failure).isInstanceOf(SecurityException::class.java)
        }

    // ---- the Blocked folder (step 2.17) ----

    /** Every protection is for a message the user might still want; blocking says they do not. */
    @Test
    fun `in Blocked an old message goes whatever it is`() =
        runTest {
            saved[BLOCKED] = Contact("Sakura")
            inBlocked(1, isRead = false)
            inBlocked(2, box = MessageBox.SENT)
            inBlocked(3, timestamp = 0) // undated: deliberate, the owner's choice
            inBlocked(4, body = "You paid Rs 500 from a/c XX1234")
            pins.setPinned(listOf(9), pinned = true, now = 1)

            val result = clean.run(otpsOn.copy(blockedCountSeen = true))

            assertThat(messages.deletedMessages.flatten()).containsExactly(ref(1), ref(2), ref(3), ref(4))
            assertThat(result).isEqualTo(AutoClean.Result(0, 0, blocked = 4))
        }

    @Test
    fun `in Blocked a newer message stays, and so do a draft and an unsent one`() =
        runTest {
            inBlocked(1, ageDays = 6.0)
            inBlocked(2, box = MessageBox.DRAFT)
            inBlocked(3, box = MessageBox.OUTBOX)
            inBlocked(4, box = MessageBox.FAILED)
            inBlocked(5, box = MessageBox.QUEUED)
            inBlocked(6, box = MessageBox.UNKNOWN)

            assertThat(selected(otpsOn).blocked).isEmpty()
        }

    @Test
    fun `with both switches on Blocked uses the longer age`() =
        runTest {
            inBlocked(1, ageDays = 20.0)
            inBlocked(2, ageDays = 40.0)

            assertThat(selected(bothOn).blocked).containsExactly(ref(2))
            assertThat(selected(promosOn).blocked).containsExactly(ref(2))
            assertThat(selected(otpsOn).blocked).containsExactly(ref(1), ref(2))
        }

    @Test
    fun `with neither switch on Blocked is left alone`() =
        runTest {
            inBlocked(1)

            assertThat(selected(AutoCleanSettings()).blocked).isEmpty()
        }

    /** The folder's own rule: a group with one member not blocked is in the inbox. */
    @Test
    fun `a group thread with someone not blocked is not in Blocked`() =
        runTest {
            inBlocked(1, isRead = false)
            messages.conversations.value = listOf(conversation(9, listOf(BLOCKED, "+919876500001")))

            assertThat(selected(otpsOn).blocked).isEmpty()
        }

    @Test
    fun `the count shown includes Blocked, and a run takes at most the cap of it`() =
        runTest {
            repeat(AutoClean.CAP_PER_RUN + 1) { inBlocked(it + 1L) }

            assertThat(clean.preview(otpsOn).total).isEqualTo(AutoClean.CAP_PER_RUN + 1)
            assertThat(clean.run(otpsOn.copy(blockedCountSeen = true)).blocked).isEqualTo(AutoClean.CAP_PER_RUN)
        }

    /** A switch turned on before this step was consented to for less: nothing in Blocked until the count is seen. */
    @Test
    fun `until the count has been seen a run leaves Blocked alone and cleans the rest`() =
        runTest {
            inBlocked(1)
            code(2)

            val result = clean.run(otpsOn)

            assertThat(messages.deletedMessages.flatten()).containsExactly(ref(2))
            assertThat(result).isEqualTo(AutoClean.Result(1, 0))
            assertThat(clean.preview(otpsOn).blocked).isEqualTo(1)
        }

    /** Switching off the longer one shortens Blocked's age, so more goes: it has to be confirmed. */
    @Test
    fun `a change that shortens the age in Blocked counts as enlarging`() {
        assertThat(bothOn.isEnlargedBy(bothOn.copy(promoEnabled = false))).isTrue()
        assertThat(bothOn.isEnlargedBy(bothOn.copy(otpEnabled = false))).isFalse()
        assertThat(bothOn.isEnlargedBy(AutoCleanSettings())).isFalse()
    }

    private fun conversation(
        threadId: Long,
        addresses: List<String>,
    ) = Conversation(
        threadId = threadId,
        timestamp = 1_000L,
        snippet = "x",
        messageCount = 1,
        isRead = true,
        recipientIds = addresses.indices.map { it.toLong() },
        addresses = addresses,
    )

    @Suppress("LongParameterList")
    private suspend fun inBlocked(
        id: Long,
        body: String = "Flat 50% off today",
        ageDays: Double = 40.0,
        timestamp: Long? = null,
        isRead: Boolean = true,
        box: MessageBox = MessageBox.INBOX,
    ) {
        blockList.blockAddress(BLOCKED)
        messages.conversations.value = listOf(conversation(9, listOf(BLOCKED)))
        add(id, body, Category.PERSONAL, null, Reason.CONTENT, ageDays, null, timestamp, isRead, box, BLOCKED)
        inThread(9, id)
    }

    // ---- what blocking would delete (step 2.29) ----

    @Test
    fun `blocking is counted as what goes now and what goes later`() =
        runTest {
            fromSender(1, ageDays = 40.0)
            fromSender(2, ageDays = 40.0, box = MessageBox.SENT)
            fromSender(3, ageDays = 2.0)
            fromSender(4, box = MessageBox.DRAFT)
            pins.setPinned(listOf(9), pinned = true, now = 1)

            val impact = clean.blockImpact(BLOCKED, otpsOn.copy(blockedCountSeen = true))

            assertThat(impact).isEqualTo(AutoClean.BlockImpact(now = 2, later = 1, days = 7))
            assertThat(messages.deletedMessages).isEmpty()
        }

    /** A warning about a deletion that will not happen teaches the user to tap through. */
    @Test
    fun `there is nothing to warn about unless a run would delete in Blocked`() =
        runTest {
            fromSender(1, ageDays = 40.0)
            val on = otpsOn.copy(blockedCountSeen = true)

            assertThat(clean.blockImpact(BLOCKED, AutoCleanSettings(blockedCountSeen = true))).isNull()
            assertThat(clean.blockImpact(BLOCKED, otpsOn)).isNull()
            holdsRole = false
            assertThat(clean.blockImpact(BLOCKED, on)).isNull()
            holdsRole = true
            contacts.permitted = false
            assertThat(clean.blockImpact(BLOCKED, on)).isNull()
        }

    /** In a group with someone not blocked, blocking this sender moves nothing to Blocked. */
    @Test
    fun `only the threads the block would move are counted`() =
        runTest {
            fromSender(1, ageDays = 40.0)
            messages.conversations.value = listOf(conversation(9, listOf(BLOCKED, "+919876500001")))

            assertThat(clean.blockImpact(BLOCKED, otpsOn.copy(blockedCountSeen = true))).isNull()
        }

    /** A thread from [BLOCKED], not yet blocked. */
    private suspend fun fromSender(
        id: Long,
        ageDays: Double = 40.0,
        box: MessageBox = MessageBox.INBOX,
    ) {
        messages.conversations.value = listOf(conversation(9, listOf(BLOCKED)))
        add(id, "See you", Category.PERSONAL, null, Reason.CONTENT, ageDays, null, null, true, box, BLOCKED)
        inThread(9, id)
        messages.messages.value = messages.pageable.filter { it.threadId == 9L }
    }

    // ---- pinned conversations (FR-M16, step 2.5a) ----

    @Test
    fun `a code or a promotion in a pinned conversation is kept, and the rest of the run is not`() =
        runTest {
            code(1)
            promo(2)
            code(3)
            inThread(8, 1, 2)
            pins.setPinned(listOf(8), pinned = true, now = 1)

            assertThat(selected(bothOn).otps).containsExactly(ref(3))
            assertThat(selected(bothOn).promotions).isEmpty()
            assertThat(clean.run(bothOn)).isEqualTo(AutoClean.Result(1, 0))
            assertThat(messages.deletedMessages.flatten()).containsExactly(ref(3))
        }

    @Test
    fun `unpinning puts a conversation back in reach`() =
        runTest {
            code(1)
            inThread(8, 1)
            pins.setPinned(listOf(8), pinned = true, now = 1)
            pins.setPinned(listOf(8), pinned = false, now = 2)

            assertThat(selected(otpsOn).otps).containsExactly(ref(1))
        }

    @Test
    fun `an archived conversation that is not pinned is still cleaned`() =
        runTest {
            code(1)
            inThread(8, 1)
            pins.setArchived(listOf(8), archived = true, now = 1)

            assertThat(selected(otpsOn).otps).containsExactly(ref(1))
        }

    @Test
    fun `a pin that cannot be read deletes nothing and says so`() =
        runTest {
            code(1)
            pins.readFailure = IllegalStateException("not opened")

            val failure = runCatching { clean.run(bothOn) }.exceptionOrNull()

            // Fails closed, unlike the inbox's read of the same table: "nothing is pinned" is
            // the one wrong answer that deletes a message the user said to keep (ADR-0021).
            assertThat(failure).isInstanceOf(IllegalStateException::class.java)
            assertThat(messages.deletedMessages).isEmpty()
        }

    @Test
    fun `the pins are not asked about when nothing was labelled`() =
        runTest {
            add(1, "482913 is your OTP", ageDays = 30.0)
            pins.readFailure = IllegalStateException("not opened")

            assertThat(selected(bothOn).otps).isEmpty()
        }

    // ---- fixtures ----

    /** Moves the messages with these ids to [threadId], which every fixture below puts in thread 7. */
    private fun inThread(
        threadId: Long,
        vararg ids: Long,
    ) {
        messages.pageable.replaceAll { if (it.id in ids) it.copy(threadId = threadId) else it }
    }

    private suspend fun selected(settings: AutoCleanSettings) = clean.select(settings)

    private fun ref(id: Long) = MessageRef(id, MessageKind.SMS)

    @Suppress("LongParameterList")
    private suspend fun code(
        id: Long,
        body: String = "482913 is your OTP for HDFC Bank. Do not share.",
        otp: String? = "482913",
        category: Category = Category.TRANSACTIONAL,
        ageDays: Double = 30.0,
        ageMillis: Long? = null,
        timestamp: Long? = null,
        isRead: Boolean = true,
        box: MessageBox = MessageBox.INBOX,
        address: String = "VM-HDFCBK-T",
    ) = add(id, body, category, otp, Reason.CONTENT, ageDays, ageMillis, timestamp, isRead, box, address)

    @Suppress("LongParameterList")
    private suspend fun promo(
        id: Long,
        body: String = "Flat 60% off, shop now",
        otp: String? = null,
        reason: Reason = Reason.DLT_SUFFIX,
        category: Category = Category.PROMOTIONAL,
        kind: MessageKind = MessageKind.SMS,
        ageDays: Double = 60.0,
        ageMillis: Long? = null,
        timestamp: Long? = null,
        isRead: Boolean = true,
        box: MessageBox = MessageBox.INBOX,
        address: String = "AX-SHOP-P",
    ) = add(id, body, category, otp, reason, ageDays, ageMillis, timestamp, isRead, box, address, kind)

    @Suppress("LongParameterList")
    private suspend fun add(
        id: Long,
        body: String,
        category: Category? = null,
        otp: String? = null,
        reason: Reason = Reason.CONTENT,
        ageDays: Double = 30.0,
        ageMillis: Long? = null,
        timestamp: Long? = null,
        isRead: Boolean = true,
        box: MessageBox = MessageBox.INBOX,
        address: String = "VM-HDFCBK-T",
        kind: MessageKind = MessageKind.SMS,
    ) {
        val at = timestamp ?: (NOW - (ageMillis ?: (ageDays * DAY).toLong()))
        messages.pageable +=
            Message(
                id = id,
                threadId = 7,
                address = address,
                body = body,
                timestamp = at,
                box = box,
                isRead = isRead,
                kind = kind,
            )
        if (category != null) {
            labels.save(
                MessageLabel(
                    message = MessageRef(id, kind),
                    threadId = 7,
                    sender = SenderParser.blockKey(address),
                    classification = Classification(category, reason, 0.9f, otp),
                    classifierVersion = 1,
                    classifiedAt = 1,
                ),
                messageDate = at,
            )
        }
    }

    private companion object {
        const val NOW = 1_800_000_000_000L
        const val BLOCKED = "+919876500000"
        val DAY = TimeUnit.DAYS.toMillis(1)
    }
}
