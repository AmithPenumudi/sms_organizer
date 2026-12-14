package app.smsorganizer.core.domain

import app.smsorganizer.core.classifier.Classifier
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
 * **TC-MUTE-01 and TC-MUTE-02**, the receive half (step 2.5b, ADR-0023): a message in a muted
 * conversation produces **no notification**, is otherwise received exactly like any other, and
 * does not mute anything else. Both arrival paths, because both go through `ClassifyAndNotify`.
 */
class ArrivalMuteTest {
    private val messages = FakeMessageRepository().apply { threadIdFor = { if (it == OTHER_SENDER) OTHER else MUTED } }
    private val notifier = FakeNotifier()
    private val blocked = FakeBlockedSenderRepository()
    private val labels = FakeLabelRepository()
    private val organised = FakeConversationMetaRepository(mapOf(MUTED to ConversationOrganisation(muted = true)))
    private val failures = mutableListOf<Pair<String, Throwable>>()

    private fun sms() =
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
        )

    private fun mms() =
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
        )

    private fun incoming(address: String = SENDER) =
        IncomingSms(address = address, body = "are you there?", sentAt = 1L, receivedAt = 2L)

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
    fun `an SMS in a muted conversation is stored and not announced`() =
        runTest {
            sms()(incoming())

            assertThat(messages.inserted).hasSize(1)
            assertThat(notifier.shown).isEmpty()
            assertThat(failures).isEmpty()
        }

    @Test
    fun `an MMS in a muted conversation is stored and not announced`() =
        runTest {
            mms()(incomingMms)

            assertThat(messages.insertedMms).hasSize(1)
            assertThat(notifier.shown).isEmpty()
        }

    @Test
    fun `a muted message is still classified and labelled, and marked seen but not read`() =
        runTest {
            sms()(incoming())

            assertThat(labels.saved).hasSize(1)
            // Seen: or the platform announces it itself, which would undo the mute. Not read: the
            // thread keeps its unread count (TC-MUTE-01).
            assertThat(messages.markedSeen).hasSize(1)
            assertThat(messages.markedRead).isEmpty()
        }

    @Test
    fun `a conversation that is not muted still notifies`() =
        runTest {
            organised.organised.value = emptyMap()

            sms()(incoming())

            assertThat(notifier.shown).hasSize(1)
        }

    @Test
    fun `muting one conversation does not mute the sender's other threads -- TC-MUTE-02`() =
        runTest {
            // The same sender, a second thread (a group, a new number, the provider decides):
            var arrivals = 0
            messages.threadIdFor = { if (arrivals++ == 0) MUTED else OTHER }

            sms()(incoming())
            sms()(incoming().copy(body = "second"))

            assertThat(notifier.shown).hasSize(1)
            assertThat(
                notifier.shown
                    .single()
                    .message.threadId,
            ).isEqualTo(OTHER)
        }

    @Test
    fun `muting is not blocking -- the muted thread is still in the inbox`() =
        runTest {
            sms()(incoming())

            assertThat(blocked.asked).hasSize(1)
            assertThat(blocked.blocked.value).isEmpty()
        }

    @Test
    fun `the mute is asked about the thread the message arrived in`() =
        runTest {
            sms()(incoming(OTHER_SENDER))

            assertThat(organised.muteAsked).containsExactly(OTHER)
        }

    @Test
    fun `a muted archived thread still comes back to the inbox, silently`() =
        runTest {
            organised.organised.value =
                mapOf(MUTED to ConversationOrganisation(muted = true, archived = true, archivedAt = 3))

            sms()(incoming())

            assertThat(organised.organised.value[MUTED]?.archived).isFalse()
            assertThat(organised.organised.value[MUTED]?.muted).isTrue()
            assertThat(notifier.shown).isEmpty()
        }

    @Test
    fun `a mute that cannot be read notifies, and says so -- it fails open`() =
        runTest {
            organised.muteReadFailure = IllegalStateException("database unavailable")

            sms()(incoming())

            assertThat(notifier.shown).hasSize(1)
            assertThat(failures.map { it.first }).containsExactly("isMuted")
        }

    @Test
    fun `a blocked sender is not announced whatever the mute says, and the mute is not asked`() =
        runTest {
            blocked.blockAddress(SENDER)
            organised.organised.value = emptyMap()

            sms()(incoming())

            assertThat(notifier.shown).isEmpty()
            assertThat(organised.muteAsked).isEmpty()
        }

    @Test
    fun `a redelivered message in a muted thread is still not announced`() =
        runTest {
            messages.duplicateAddresses += SENDER

            sms()(incoming())

            assertThat(notifier.shown).isEmpty()
            assertThat(organised.muteAsked).isEmpty()
        }

    private companion object {
        const val MUTED = 42L
        const val OTHER = 43L
        const val SENDER = "+919876500000"
        const val OTHER_SENDER = "+919876500001"
        const val NOW = 1_700_000_005_000L
    }
}
