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
 * TC-ARCH-02, the receive half (step 2.5a, ADR-0022): **a message arriving in an archived thread
 * un-archives it and notifies**. An archive that swallowed a message silently would be
 * indistinguishable from losing it (NFR-3).
 *
 * Both arrival paths, because both go through `ClassifyAndNotify` and a rule written in one of
 * them would be a rule the other one does not have.
 */
class ArrivalUnarchivesTest {
    private val messages = FakeMessageRepository().apply { threadIdFor = { THREAD } }
    private val notifier = FakeNotifier()
    private val blocked = FakeBlockedSenderRepository()
    private val organised = FakeConversationMetaRepository(mapOf(THREAD to archived()))
    private val failures = mutableListOf<Pair<String, Throwable>>()

    private fun sms() =
        ProcessIncomingSms(
            messages,
            FakeContactRepository(),
            Classifier()::classify,
            FakeLabelRepository(),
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
            FakeLabelRepository(),
            { NOW },
            notifier,
            blocked,
            { stage, failure -> failures += stage to failure },
            organised,
        )

    private val incoming = IncomingSms(address = "+919876500000", body = "are you there?", sentAt = 1L, receivedAt = 2L)

    private val incomingMms =
        IncomingMms(
            from = "+919876500000",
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
    fun `an SMS in an archived thread un-archives it and notifies`() =
        runTest {
            sms()(incoming)

            assertThat(organised.organised.value[THREAD]?.archived).isFalse()
            assertThat(organised.organised.value[THREAD]?.archivedAt).isNull()
            assertThat(notifier.shown).hasSize(1)
            assertThat(failures).isEmpty()
        }

    @Test
    fun `an MMS in an archived thread un-archives it and notifies`() =
        runTest {
            mms()(incomingMms)

            assertThat(organised.organised.value[THREAD]?.archived).isFalse()
            assertThat(notifier.shown).hasSize(1)
            assertThat(failures).isEmpty()
        }

    @Test
    fun `the user is told first and the thread is un-archived second`() =
        runTest {
            var toldBefore = -1
            organised.onArrival = { toldBefore = notifier.shown.size }

            sms()(incoming)

            assertThat(toldBefore).isEqualTo(1)
        }

    @Test
    fun `an archive that cannot be written costs the un-archive and nothing else`() =
        runTest {
            organised.writeFailure = IllegalStateException("database unavailable")

            sms()(incoming)

            // The notification is up and the message is stored and marked seen; the thread stays
            // archived, which is the residual risk ADR-0022 names, and the failure is reported.
            assertThat(notifier.shown).hasSize(1)
            assertThat(messages.markedSeen).hasSize(1)
            assertThat(failures.map { it.first }).containsExactly("unarchiveOnArrival")
            assertThat(organised.organised.value[THREAD]?.archived).isTrue()
        }

    @Test
    fun `a blocked sender's message does not un-archive the thread`() =
        runTest {
            blocked.blockAddress("+919876500000")

            sms()(incoming)

            // Blocking hides the thread whatever the archive says, and nothing was announced.
            assertThat(organised.arrivals).isEmpty()
            assertThat(organised.organised.value[THREAD]?.archived).isTrue()
            assertThat(notifier.shown).isEmpty()
        }

    @Test
    fun `a pinned archived thread comes back pinned`() =
        runTest {
            organised.organised.value = mapOf(THREAD to archived().copy(pinned = true, pinnedAt = 5L))

            sms()(incoming)

            assertThat(
                organised.organised.value[THREAD],
            ).isEqualTo(ConversationOrganisation(pinned = true, pinnedAt = 5L))
        }

    @Test
    fun `a message in a thread that is not archived changes nothing`() =
        runTest {
            organised.organised.value = mapOf(THREAD to ConversationOrganisation(pinned = true, pinnedAt = 5L))

            sms()(incoming)

            assertThat(
                organised.organised.value[THREAD],
            ).isEqualTo(ConversationOrganisation(pinned = true, pinnedAt = 5L))
            assertThat(notifier.shown).hasSize(1)
        }

    @Test
    fun `a redelivered message does not un-archive a thread the user archived since`() =
        runTest {
            sms()(incoming)
            organised.organised.value = mapOf(THREAD to archived())
            messages.duplicateAddresses += incoming.address

            // The same message again: Android redelivers, nothing new has arrived.
            sms()(incoming)

            assertThat(organised.organised.value[THREAD]?.archived).isTrue()
            assertThat(notifier.shown).hasSize(1)
        }

    private fun archived() = ConversationOrganisation(archived = true, archivedAt = 3L)

    private companion object {
        const val THREAD = 42L
        const val NOW = 1_700_000_005_000L
    }
}
