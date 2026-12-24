package app.smsorganizer.core.domain

import app.smsorganizer.core.classifier.Classifier
import app.smsorganizer.core.model.Classification
import app.smsorganizer.core.model.ConversationOrganisation
import app.smsorganizer.core.model.IncomingMms
import app.smsorganizer.core.model.IncomingMmsPart
import app.smsorganizer.core.model.IncomingSms
import app.smsorganizer.core.testing.FakeBlockedSenderRepository
import app.smsorganizer.core.testing.FakeContactRepository
import app.smsorganizer.core.testing.FakeConversationMetaRepository
import app.smsorganizer.core.testing.FakeLabelRepository
import app.smsorganizer.core.testing.FakeMessageRepository
import app.smsorganizer.core.testing.FakeNotifier
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

/**
 * **TC-NOTIF-01 to TC-NOTIF-05** (FR-S12, step 2.10, ADR-0041): a message on a channel the user
 * switched off is received exactly like any other and **not announced**, the switch **fails
 * open**, and it is asked **last** -- after a block and after a mute, both of which already
 * answered.
 *
 * `channelEnabled` is a function here rather than a repository, because the classification-to-
 * channel mapping belongs to `core:notifications` and this module may not see it. What these tests
 * prove is that the use case asks it about the verdict it classified and honours the answer; that
 * the mapping itself is right is `:app`'s `ChannelSuppressionTest`.
 *
 * **Not one of these leans on the `{ true }` default.** Every construction below passes a
 * `channelEnabled`, because a test of a switch that took the default would be a test of nothing --
 * the same shape as the corruption test 1.8 shipped before it was found to be testing its own
 * double (docs/07 §7.4).
 */
class ArrivalChannelSwitchTest {
    private val messages = FakeMessageRepository().apply { threadIdFor = { THREAD } }
    private val notifier = FakeNotifier()
    private val blocked = FakeBlockedSenderRepository()
    private val labels = FakeLabelRepository()
    private val organised = FakeConversationMetaRepository()
    private val failures = mutableListOf<Pair<String, Throwable>>()

    /** Every verdict the switch was consulted about, in order. */
    private val asked = mutableListOf<Classification>()

    private fun sms(channelEnabled: suspend (Classification) -> Boolean) =
        ProcessIncomingSms(
            messages,
            FakeContactRepository(),
            Classifier()::classify,
            labels,
            { NOW },
            notifier,
            blocked,
            { stage, failure -> failures += stage to failure },
            organised,
            channelEnabled = { verdict ->
                asked += verdict
                channelEnabled(verdict)
            },
        )

    private fun mms(channelEnabled: suspend (Classification) -> Boolean) =
        ProcessIncomingMms(
            messages,
            FakeContactRepository(),
            Classifier()::classify,
            labels,
            { NOW },
            notifier,
            blocked,
            { stage, failure -> failures += stage to failure },
            organised,
            channelEnabled = { verdict ->
                asked += verdict
                channelEnabled(verdict)
            },
        )

    private fun incoming() = IncomingSms(address = SENDER, body = "are you there?", sentAt = 1L, receivedAt = 2L)

    private val incomingMms =
        IncomingMms(
            from = SENDER,
            to = listOf("+919000000000"),
            subject = null,
            parts = listOf(IncomingMmsPart("text/plain", null, null, "look at this", ByteArray(0))),
            sentAt = 1L,
            receivedAt = 2L,
            messageId = "mid-1",
            transactionId = "t1",
            bodyContentType = "application/vnd.wap.multipart.related",
        )

    @Test
    fun `an SMS on a switched-off channel is stored and not announced -- TC-NOTIF-01`() =
        runTest {
            sms { false }(incoming())

            assertThat(messages.inserted).hasSize(1)
            assertThat(notifier.shown).isEmpty()
            assertThat(failures).isEmpty()
        }

    @Test
    fun `an MMS on a switched-off channel is stored and not announced -- TC-NOTIF-01`() =
        runTest {
            mms { false }(incomingMms)

            assertThat(messages.insertedMms).hasSize(1)
            assertThat(notifier.shown).isEmpty()
        }

    @Test
    fun `a channel that is still on notifies -- TC-NOTIF-01`() =
        runTest {
            sms { true }(incoming())

            assertThat(notifier.shown).hasSize(1)
        }

    /**
     * **TC-NOTIF-02**, and the one this step was most likely to get wrong: the switch sits inside
     * the same `if` as the mute and is **not** a fourth early `return`. The label, the seen mark
     * and the un-archive are about the message *existing*; only the notification is about
     * announcing it.
     *
     * *Which* of the three a stray `return` takes with it depends on where it is put, and this
     * test alone does not catch every placement: a `return` after `saveLabel` and `markSeen`
     * leaves both of those intact, and the measured mutant for it (docs/07 §3.12) is caught by
     * the un-archive test below rather than by this one. The un-archive is the one that always
     * goes, because it is the only one that happens *after* the notification.
     */
    @Test
    fun `a switched-off channel suppresses the notification and nothing else -- TC-NOTIF-02`() =
        runTest {
            sms { false }(incoming())

            assertThat(labels.saved).hasSize(1)
            assertThat(messages.markedSeen).hasSize(1)
            // Seen, never read: the thread keeps its unread count, as a muted thread does.
            assertThat(messages.markedRead).isEmpty()
            assertThat(notifier.shown).isEmpty()
        }

    @Test
    fun `a switched-off channel still brings an archived thread back -- TC-NOTIF-02`() =
        runTest {
            organised.organised.value = mapOf(THREAD to ConversationOrganisation(archived = true, archivedAt = 3))

            sms { false }(incoming())

            assertThat(organised.organised.value[THREAD]?.archived).isFalse()
            assertThat(notifier.shown).isEmpty()
        }

    /**
     * **TC-NOTIF-03**: the switch is asked about the verdict this message was actually classified
     * as, not about a default or about the previous message. Everything downstream -- which
     * channel, and so which switch -- hangs off this one value.
     */
    @Test
    fun `the switch is asked about the verdict that was classified -- TC-NOTIF-03`() =
        runTest {
            sms { true }(incoming())

            assertThat(asked).hasSize(1)
            // The very verdict the notification is built from, not a default and not a copy:
            // which channel, and so which switch, hangs entirely off this value.
            assertThat(asked.single()).isEqualTo(notifier.shown.single().classification)
        }

    /**
     * **TC-NOTIF-04**, the fail-open requirement. A preference that cannot be read means
     * "announce it": the one thing worse than an unwanted notification is a message the user was
     * never told about. The failure is reported, never swallowed silently.
     *
     * The mutant for this is flipping `getOrDefault(true)` to `getOrDefault(false)` in
     * `ClassifyAndNotify.channelAllows`; see docs/07 §3.12 for what it printed.
     */
    @Test
    fun `a preference that cannot be read notifies, and says so -- TC-NOTIF-04`() =
        runTest {
            sms { throw IllegalStateException("settings unavailable") }(incoming())

            assertThat(notifier.shown).hasSize(1)
            assertThat(failures.map { it.first }).containsExactly("channelEnabled")
        }

    @Test
    fun `a preference that cannot be read still stores and labels the message -- TC-NOTIF-04`() =
        runTest {
            sms { throw IllegalStateException("settings unavailable") }(incoming())

            assertThat(messages.inserted).hasSize(1)
            assertThat(labels.saved).hasSize(1)
        }

    /**
     * **TC-NOTIF-05**, the precedence. All three suppressions only ever suppress, so the order
     * cannot change the outcome -- but it does decide how much work is done, and a block is
     * asked first precisely so that nothing else is.
     */
    @Test
    fun `a blocked sender is not announced and the switch is never asked -- TC-NOTIF-05`() =
        runTest {
            blocked.blockAddress(SENDER)

            sms { true }(incoming())

            assertThat(notifier.shown).isEmpty()
            assertThat(asked).isEmpty()
        }

    @Test
    fun `a muted thread is not announced and the switch is never asked -- TC-NOTIF-05`() =
        runTest {
            organised.organised.value = mapOf(THREAD to ConversationOrganisation(muted = true))

            sms { true }(incoming())

            assertThat(notifier.shown).isEmpty()
            assertThat(asked).isEmpty()
        }

    @Test
    fun `a switched-off channel does not stop the block list being asked -- TC-NOTIF-05`() =
        runTest {
            sms { false }(incoming())

            assertThat(blocked.asked).hasSize(1)
            assertThat(organised.muteAsked).containsExactly(THREAD)
        }

    private companion object {
        const val THREAD = 42L
        const val SENDER = "+919876500000"
        const val NOW = 1_700_000_005_000L
    }
}
