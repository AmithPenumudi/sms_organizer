package app.smsorganizer.debug

import android.app.Application
import android.provider.Telephony
import android.telephony.SubscriptionManager
import androidx.test.core.app.ApplicationProvider
import app.smsorganizer.core.classifier.Classifier
import app.smsorganizer.core.domain.ProcessIncomingSms
import app.smsorganizer.core.model.Category
import app.smsorganizer.core.model.Message
import app.smsorganizer.core.telephony.SmsReceiveHost
import app.smsorganizer.core.testing.FakeBlockedSenderRepository
import app.smsorganizer.core.testing.FakeContactRepository
import app.smsorganizer.core.testing.FakeConversationMetaRepository
import app.smsorganizer.core.testing.FakeLabelRepository
import app.smsorganizer.core.testing.FakeMessageRepository
import app.smsorganizer.core.testing.FakeNotifier
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The injector with the **real receiver and the real use case** behind it (step 2.8g, ADR-0035, TC-SIM-05..): an
 * alphanumeric
 * sender goes through `SmsDeliverReceiver.onReceive`, PDU parsing and `ProcessIncomingSms`, and what comes out is what
 * a stored,
 * classified, notified message looks like. Only the provider, contacts and the notifier are fakes.
 *
 * **What this does not prove, and the injector's own comment says so:** `goAsync()` returns null outside a real
 * broadcast, so the
 * receiver runs its **null branch** here, the path no real message takes. All that is claimed is that this branch does
 * not throw
 * and stores the message. The `goAsync` lifecycle (the work finishing inside the budget, `finish()` always called) is
 * not covered
 * and stays device-row material (TC-RX-02/03).
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = SimulateIncomingSmsTest.HostApplication::class)
class SimulateIncomingSmsTest {
    class HostApplication :
        Application(),
        SmsReceiveHost {
        override lateinit var processIncomingSms: ProcessIncomingSms
        override lateinit var applicationScope: CoroutineScope
    }

    private val app = ApplicationProvider.getApplicationContext<HostApplication>()
    private val messages = FakeMessageRepository()
    private val labels = FakeLabelRepository()
    private val notifier = FakeNotifier()
    private val failures = mutableListOf<Pair<String, Throwable>>()

    private fun TestScope.host() {
        val classifier = Classifier()
        app.processIncomingSms =
            ProcessIncomingSms(
                messages = messages,
                contacts = FakeContactRepository(emptyMap()),
                classify = classifier::classify,
                labels = labels,
                now = { 0L },
                notifier = notifier,
                blockedSenders = FakeBlockedSenderRepository(),
                reportFailure = { stage, failure -> failures += stage to failure },
                organised = FakeConversationMetaRepository(),
            )
        app.applicationScope = this
    }

    // ---- TC-SIM-05: an alphanumeric sender, end to end through the real receiver ----

    @Test
    fun `a DLT header is stored as it was sent, classified by its suffix, and notified`() =
        runTest {
            host()

            SimulateIncomingSms.deliver(app, "AX-HDFCBK-T", "Rs.500 debited from a/c XX1234", sentAt = SENT_AT)
            testScheduler.advanceUntilIdle()

            val stored = messages.inserted.single()
            assertThat(stored.address).isEqualTo("AX-HDFCBK-T")
            assertThat(stored.body).isEqualTo("Rs.500 debited from a/c XX1234")
            assertThat(stored.sentAt).isEqualTo(SENT_AT / 1000 * 1000)
            assertThat(
                labels.saved
                    .single()
                    .classification.category,
            ).isEqualTo(Category.TRANSACTIONAL)
            assertThat(notifier.shown).hasSize(1)
            assertThat(failures).isEmpty()
        }

    @Test
    fun `the promotional suffix is read from the sender that arrived, not from the body`() =
        runTest {
            host()

            SimulateIncomingSms.deliver(app, "AD-BIGBAS-P", "Rs 500 credited as cashback", sentAt = SENT_AT)
            testScheduler.advanceUntilIdle()

            assertThat(
                labels.saved
                    .single()
                    .classification.category,
            ).isEqualTo(Category.PROMOTIONAL)
        }

    @Test
    fun `a long message arrives as one`() =
        runTest {
            host()
            val body = (0 until 400).joinToString("") { ((it % 26) + 'a'.code).toChar().toString() }

            SimulateIncomingSms.deliver(app, "AX-HDFCBK-T", body, sentAt = SENT_AT)
            testScheduler.advanceUntilIdle()

            assertThat(messages.inserted.single().body).isEqualTo(body)
        }

    @Test
    fun `a body in another script arrives whole`() =
        runTest {
            host()

            SimulateIncomingSms.deliver(app, "+919876500000", "नमस्ते", sentAt = SENT_AT)
            testScheduler.advanceUntilIdle()

            assertThat(messages.inserted.single().body).isEqualTo("नमस्ते")
            assertThat(messages.inserted.single().address).isEqualTo("+919876500000")
        }

    // ---- TC-SIM-06: what is settable, and what is deliberately not ----

    @Test
    fun `the SIM is the subscription the broadcast carries, and none is none`() =
        runTest {
            host()

            SimulateIncomingSms.deliver(app, "AX-HDFCBK-T", "one", sentAt = SENT_AT, subscriptionId = 3)
            SimulateIncomingSms.deliver(app, "AX-HDFCBK-T", "two", sentAt = SENT_AT)
            testScheduler.advanceUntilIdle()

            assertThat(
                messages.inserted.map { it.subscriptionId },
            ).containsExactly(3, Message.UNKNOWN_SUBSCRIPTION).inOrder()
        }

    /** `receivedAt` is the phone's clock, as for a real message: the injector offers no way to set it. */
    @Test
    fun `the receiving phone's own clock stamps receivedAt`() =
        runTest {
            host()
            val before = System.currentTimeMillis()

            SimulateIncomingSms.deliver(app, "AX-HDFCBK-T", "x", sentAt = SENT_AT)
            testScheduler.advanceUntilIdle()

            assertThat(messages.inserted.single().receivedAt).isAtLeast(before)
        }

    @Test
    fun `the broadcast has the shape a radio-driven SMS_DELIVER has`() {
        val intent = SimulateIncomingSms.intent("AX-HDFCBK-T", "a".repeat(200), SENT_AT, subscriptionId = 2)

        assertThat(intent.action).isEqualTo(Telephony.Sms.Intents.SMS_DELIVER_ACTION)
        assertThat(intent.getStringExtra("format")).isEqualTo("3gpp")
        assertThat(intent.getIntExtra(SubscriptionManager.EXTRA_SUBSCRIPTION_INDEX, -1)).isEqualTo(2)
        // Every part of one message travels in one broadcast, in order, as the platform delivers a reassembled message.
        assertThat(Telephony.Sms.Intents.getMessagesFromIntent(intent)).hasLength(2)
    }

    /** A message whose PDU cannot be built is not half-delivered: nothing is stored. */
    @Test
    fun `a sender that cannot be encoded delivers nothing`() =
        runTest {
            host()

            val thrown =
                runCatching {
                    SimulateIncomingSms.deliver(
                        app,
                        "ABCDEFGHIJKL",
                        "x",
                        sentAt = SENT_AT,
                    )
                }.exceptionOrNull()
            testScheduler.advanceUntilIdle()

            assertThat(thrown).isInstanceOf(IllegalArgumentException::class.java)
            assertThat(messages.inserted).isEmpty()
        }

    private companion object {
        const val SENT_AT = 1_796_117_415_000L
    }
}
