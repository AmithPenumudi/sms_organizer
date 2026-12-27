package app.smsorganizer.core.telephony

import android.app.Application
import android.content.Intent
import android.provider.Telephony
import androidx.test.core.app.ApplicationProvider
import app.smsorganizer.core.domain.BlockedSenderRepository
import app.smsorganizer.core.domain.ContactRepository
import app.smsorganizer.core.domain.ConversationMetaRepository
import app.smsorganizer.core.domain.LabelRepository
import app.smsorganizer.core.domain.MessageRepository
import app.smsorganizer.core.domain.Notifier
import app.smsorganizer.core.domain.ProcessIncomingSms
import app.smsorganizer.core.model.Category
import app.smsorganizer.core.model.Classification
import app.smsorganizer.core.model.IncomingSms
import app.smsorganizer.core.model.Message
import app.smsorganizer.core.model.MessageLabel
import app.smsorganizer.core.model.Reason
import app.smsorganizer.core.model.SenderBlockKey
import app.smsorganizer.core.testing.FakeBlockedSenderRepository
import app.smsorganizer.core.testing.FakeContactRepository
import app.smsorganizer.core.testing.FakeConversationMetaRepository
import app.smsorganizer.core.testing.FakeLabelRepository
import app.smsorganizer.core.testing.FakeMessageRepository
import app.smsorganizer.core.testing.FakeNotifier
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * TC-RX-09 (step 2.13, NFR-3): a received SMS is stored **before anything else the pipeline depends on is touched**, so
 * a receiver that hangs or is killed later loses an alert or a label, never the message.
 *
 * Every suspending dependency never returns. The others cannot hang without blocking the test's own thread, so every
 * call is also recorded and the record must be empty at the moment of the store.
 *
 * **It bounds no time** (docs/07 §3.7): that is TC-RX-10, on a phone.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = SmsStoredFirstTest.HostApplication::class)
class SmsStoredFirstTest {
    class HostApplication :
        Application(),
        SmsReceiveHost {
        override lateinit var processIncomingSms: ProcessIncomingSms
        override lateinit var applicationScope: CoroutineScope
    }

    private val app = ApplicationProvider.getApplicationContext<HostApplication>()
    private val messages = FakeMessageRepository()
    private val calls = mutableListOf<String>()
    private var calledBeforeStore: List<String>? = null

    @Test
    fun `TC-RX-09 - the message is stored before anything that can hang`() =
        runTest {
            app.processIncomingSms = pipeline()
            // Background, because the coroutine is meant to be still waiting when the test ends.
            app.applicationScope = backgroundScope

            SmsDeliverReceiver().onReceive(
                app,
                Intent(Telephony.Sms.Intents.SMS_DELIVER_ACTION)
                    .putExtra("pdus", arrayOf<Any>(Pdu.deliver("+919876500000", "On my way")))
                    .putExtra("format", "3gpp"),
            )
            testScheduler.runCurrent()

            assertThat(messages.inserted.map { it.body }).containsExactly("On my way")
            assertThat(calledBeforeStore).isEmpty()
            // The control: something after the store really is hanging, so the above was not a run that finished.
            assertThat(calls).containsExactly("isBlocked")
        }

    private fun pipeline() =
        ProcessIncomingSms(
            messages = storing(),
            contacts = contacts(),
            classify = { touched("classify", Classification(Category.PERSONAL, Reason.DEFAULT, confidence = 1f)) },
            labels = labels(),
            now = { touched("now", 0L) },
            notifier = notifier(),
            blockedSenders = blocked(),
            reportFailure = { stage, _ -> calls += "reportFailure $stage" },
            organised = organised(),
            offerCopyOtp = { hang("offerCopyOtp") },
            channelEnabled = { hang("channelEnabled") },
        )

    private fun <T> touched(
        name: String,
        value: T,
    ): T {
        calls += name
        return value
    }

    private suspend fun hang(name: String): Nothing {
        calls += name
        awaitCancellation()
    }

    private fun storing(): MessageRepository =
        object : MessageRepository by messages {
            override suspend fun insertIncoming(sms: IncomingSms) =
                messages.insertIncoming(sms).also { calledBeforeStore = calls.toList() }

            override suspend fun markSeen(message: Message) = hang("markSeen")
        }

    private fun contacts(): ContactRepository =
        object : ContactRepository by FakeContactRepository(emptyMap()) {
            override suspend fun lookup(address: String) = hang("lookup")
        }

    private fun labels(): LabelRepository =
        object : LabelRepository by FakeLabelRepository() {
            override suspend fun senderOverride(sender: SenderBlockKey) = hang("senderOverride")

            override suspend fun save(
                label: MessageLabel,
                messageDate: Long,
            ) = hang("save")
        }

    private fun blocked(): BlockedSenderRepository =
        object : BlockedSenderRepository by FakeBlockedSenderRepository() {
            override suspend fun isBlocked(key: SenderBlockKey) = hang("isBlocked")
        }

    private fun organised(): ConversationMetaRepository =
        object : ConversationMetaRepository by FakeConversationMetaRepository() {
            override suspend fun isMuted(threadId: Long) = hang("isMuted")

            override suspend fun unarchiveOnArrival(threadId: Long) = hang("unarchiveOnArrival")
        }

    private fun notifier(): Notifier {
        val fake = FakeNotifier()
        return object : Notifier by fake {
            override fun notifyIncoming(
                message: Message,
                displayName: String,
                classification: Classification,
                offerCopyOtp: Boolean,
            ) {
                calls += "notifyIncoming"
            }
        }
    }
}
