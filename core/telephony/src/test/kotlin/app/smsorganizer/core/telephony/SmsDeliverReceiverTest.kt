package app.smsorganizer.core.telephony

import android.app.Application
import android.content.Intent
import android.provider.Telephony
import androidx.test.core.app.ApplicationProvider
import app.smsorganizer.core.domain.ProcessIncomingSms
import app.smsorganizer.core.model.Category
import app.smsorganizer.core.model.Classification
import app.smsorganizer.core.model.Reason
import app.smsorganizer.core.testing.FakeBlockedSenderRepository
import app.smsorganizer.core.testing.FakeContactRepository
import app.smsorganizer.core.testing.FakeConversationMetaRepository
import app.smsorganizer.core.testing.FakeLabelRepository
import app.smsorganizer.core.testing.FakeMessageRepository
import app.smsorganizer.core.testing.FakeNotifier
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The receiver, with the real use case behind it and real PDUs in front.
 *
 * Only the fakes at the very bottom -- the provider, contacts and the notifier
 * -- stand in for anything, so these tests cover the whole of what step 1.3
 * built: PDUs joined, a row written, a verdict reached, a notification asked
 * for. The parts a JVM test cannot reach are the ones TC-RX-01..05 exist for:
 * that Android really delivers the broadcast, and that the work finishes inside
 * the time `goAsync` allows.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = SmsDeliverReceiverTest.HostApplication::class)
class SmsDeliverReceiverTest {
    class HostApplication :
        Application(),
        SmsReceiveHost {
        override lateinit var processIncomingSms: ProcessIncomingSms
        override lateinit var applicationScope: CoroutineScope
    }

    private val app = ApplicationProvider.getApplicationContext<HostApplication>()
    private val messages = FakeMessageRepository()
    private val contacts = FakeContactRepository(emptyMap())
    private val notifier = FakeNotifier()
    private val failures = mutableListOf<Pair<String, Throwable>>()
    private val receiver = SmsDeliverReceiver()

    private fun CoroutineScope.hostWith(classify: (Any) -> Classification = { TRANSACTIONAL }) {
        app.processIncomingSms =
            ProcessIncomingSms(
                messages = messages,
                contacts = contacts,
                classify = { input -> classify(input) },
                labels = FakeLabelRepository(),
                now = { 0L },
                notifier = notifier,
                blockedSenders = FakeBlockedSenderRepository(),
                reportFailure = { stage, failure -> failures += stage to failure },
                organised = FakeConversationMetaRepository(),
            )
        app.applicationScope = this
    }

    private fun deliverIntent(vararg pdus: ByteArray) =
        Intent(Telephony.Sms.Intents.SMS_DELIVER_ACTION)
            .putExtra("pdus", pdus.map { it as Any }.toTypedArray())
            .putExtra("format", "3gpp")

    @Test
    fun `a delivered SMS is stored and notified`() =
        runTest {
            hostWith()

            receiver.onReceive(app, deliverIntent(Pdu.deliver("AX-HDFCBK-T", "Rs.500 debited")))
            testScheduler.advanceUntilIdle()

            val stored = messages.inserted.single()
            assertThat(stored.address).isEqualTo("AX-HDFCBK-T")
            assertThat(stored.body).isEqualTo("Rs.500 debited")
            assertThat(notifier.shown).hasSize(1)
            assertThat(failures).isEmpty()
        }

    @Test
    fun `a multipart SMS is stored as one message`() =
        runTest {
            hostWith()

            receiver.onReceive(
                app,
                deliverIntent(
                    Pdu.deliver("+919876500000", "Part one. ", concatenation = Triple(7, 2, 1)),
                    Pdu.deliver("+919876500000", "Part two.", concatenation = Triple(7, 2, 2)),
                ),
            )
            testScheduler.advanceUntilIdle()

            // TC-RX-02's off-device half: one row, whole body.
            assertThat(messages.inserted.single().body).isEqualTo("Part one. Part two.")
        }

    @Test
    fun `the receiving phone's own clock stamps receivedAt`() =
        runTest {
            hostWith()
            val before = System.currentTimeMillis()

            receiver.onReceive(app, deliverIntent(Pdu.deliver("+919876500000", "On my way")))
            testScheduler.advanceUntilIdle()

            // `sentAt` is the sender's network's clock and can be anything;
            // `receivedAt` has to be ours, because the de-duplication window is
            // measured against it (docs/02 §4.1).
            val stored = messages.inserted.single()
            assertThat(stored.receivedAt).isAtLeast(before)
            assertThat(stored.sentAt).isEqualTo(Pdu.DEFAULT_SENT_AT)
        }

    @Test
    fun `an intent for another action is ignored`() =
        runTest {
            hostWith()

            // Carries good PDUs, so the action is the only thing that can stop
            // it: SMS_RECEIVED goes to every app, and acting on it as well
            // would store and notify every message twice.
            receiver.onReceive(
                app,
                deliverIntent(Pdu.deliver("+919876500000", "On my way"))
                    .setAction(Telephony.Sms.Intents.SMS_RECEIVED_ACTION),
            )
            testScheduler.advanceUntilIdle()

            assertThat(messages.inserted).isEmpty()
            assertThat(notifier.shown).isEmpty()
        }

    @Test
    fun `a broadcast carrying no PDUs stores nothing`() =
        runTest {
            hostWith()

            receiver.onReceive(app, Intent(Telephony.Sms.Intents.SMS_DELIVER_ACTION))
            testScheduler.advanceUntilIdle()

            assertThat(messages.inserted).isEmpty()
        }

    @Test
    fun `a provider write that fails does not crash the receiver`() =
        runTest {
            hostWith()
            messages.insertFailure = IllegalStateException("provider refused")

            receiver.onReceive(app, deliverIntent(Pdu.deliver("+919876500000", "On my way")))
            testScheduler.advanceUntilIdle()

            // The message is lost either way -- there is nowhere to put it --
            // but an exception reaching the application scope would take the
            // process down and lose every later message too.
            assertThat(notifier.shown).isEmpty()
        }

    private companion object {
        val TRANSACTIONAL = Classification(Category.TRANSACTIONAL, Reason.DEFAULT, confidence = 1f)
    }
}
