package app.smsorganizer.core.domain

import app.smsorganizer.core.classifier.Classifier
import app.smsorganizer.core.classifier.SenderParser
import app.smsorganizer.core.model.Category
import app.smsorganizer.core.model.Classification
import app.smsorganizer.core.model.Contact
import app.smsorganizer.core.model.IncomingSms
import app.smsorganizer.core.model.Reason
import app.smsorganizer.core.model.SmsInput
import app.smsorganizer.core.testing.FakeBlockedSenderRepository
import app.smsorganizer.core.testing.FakeContactRepository
import app.smsorganizer.core.testing.FakeMessageRepository
import app.smsorganizer.core.testing.FakeNotifier
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

/**
 * TC-UC-01, TC-UC-02 and the notification half of TC-UC-03 (docs/07 §3.4), and
 * TC-UC-04 / TC-BLK-01..03's receive half from step 1.6d (docs/07 §3.11).
 *
 * The order these assert is the one thing that matters most here: the message is
 * in the provider before anything that can fail has run (`02-architecture.md`
 * §4.1). Every other behaviour in this class is a consequence of that choice.
 */
class ProcessIncomingSmsTest {
    private val messages = FakeMessageRepository()
    private val notifier = FakeNotifier()
    private val blocked = FakeBlockedSenderRepository()
    private val failures = mutableListOf<Pair<String, Throwable>>()

    @Test
    fun `a received message is stored, then notified once`() =
        runTest {
            process()(arrived(body = "Rs.2,499.00 debited from a/c XX1234"))

            assertThat(messages.inserted).hasSize(1)
            assertThat(messages.inserted.single().body).isEqualTo("Rs.2,499.00 debited from a/c XX1234")

            val shown = notifier.shown.single()
            assertThat(shown.message.body).isEqualTo("Rs.2,499.00 debited from a/c XX1234")
            assertThat(shown.classification.category).isEqualTo(Category.TRANSACTIONAL)
            assertThat(failures).isEmpty()
        }

    @Test
    fun `an unsaved sender is shown by the address it arrived from`() =
        runTest {
            process()(arrived(address = "AX-HDFCBK-T"))

            // For an Indian inbox that is usually a DLT header, which is more use
            // than a number would be (ContactNaming).
            assertThat(notifier.shown.single().displayName).isEqualTo("AX-HDFCBK-T")
        }

    @Test
    fun `a saved contact is shown by name, and makes the message personal`() =
        runTest {
            val contacts = FakeContactRepository(mapOf("+919876500000" to Contact(name = "Asha")))
            val seen = mutableListOf<SmsInput>()

            process(contacts = contacts, classify = { input ->
                seen += input
                Classifier().classify(input)
            })(
                // A body the rules would otherwise call promotional, so the test
                // can tell that being a contact is what decided it.
                arrived(address = "+919876500000", body = "FLAT 60% OFF, use code SAVE60"),
            )

            assertThat(notifier.shown.single().displayName).isEqualTo("Asha")
            assertThat(seen.single().isContact).isTrue()
            assertThat(
                notifier.shown
                    .single()
                    .classification.category,
            ).isEqualTo(Category.PERSONAL)
            assertThat(
                notifier.shown
                    .single()
                    .classification.reason,
            ).isEqualTo(Reason.CONTACT)
        }

    @Test
    fun `a classifier that throws costs the verdict, not the message`() =
        runTest {
            val boom = IllegalStateException("keyword table is corrupt")

            process(classify = { throw boom })(arrived())

            // TC-UC-02: stored, notified anyway, and the failure is visible.
            assertThat(messages.inserted).hasSize(1)
            val shown = notifier.shown.single()
            assertThat(shown.classification.category).isEqualTo(Category.PERSONAL)
            assertThat(shown.classification.reason).isEqualTo(Reason.DEFAULT)
            assertThat(shown.classification.confidence).isEqualTo(0f)
            assertThat(failures.single().first).isEqualTo("classify")
            assertThat(failures.single().second).isSameInstanceAs(boom)
        }

    @Test
    fun `a redelivered message is not notified a second time`() =
        runTest {
            messages.duplicateAddresses = setOf("AX-HDFCBK-T")

            process()(arrived(address = "AX-HDFCBK-T"))

            // TC-UC-03, notification half. The provider half is in
            // TelephonyMessageRepositoryWritesTest: one row, and here one alert.
            assertThat(notifier.shown).isEmpty()
        }

    @Test
    fun `nothing is notified when the message could not be stored`() =
        runTest {
            messages.insertFailure = IllegalStateException("The Telephony provider refused the insert")

            val thrown = runCatching { process()(arrived()) }.exceptionOrNull()

            // It propagates rather than being swallowed: the receiver logs it, and
            // a notification for a message that is not in the inbox would open a
            // conversation that does not contain it.
            assertThat(thrown).hasMessageThat().contains("refused the insert")
            assertThat(notifier.shown).isEmpty()
        }

    private fun process(
        contacts: FakeContactRepository = FakeContactRepository(),
        classify: (SmsInput) -> Classification = Classifier()::classify,
    ) = ProcessIncomingSms(
        messages = messages,
        contacts = contacts,
        classify = classify,
        notifier = notifier,
        blockedSenders = blocked,
        reportFailure = { component, failure -> failures += component to failure },
    )

    @Test
    fun `a notified message is marked seen`() =
        runTest {
            process()(arrived())

            // docs/10 §4: `seen` is what stops some Android versions posting
            // their own "new message" notification beside ours. `read` stays
            // 0 -- the user has been told, not shown.
            assertThat(messages.markedSeen).containsExactly(messages.nextId - 1)
        }

    @Test
    fun `a redelivered message is not marked seen a second time`() =
        runTest {
            messages.duplicateAddresses = setOf("AX-HDFCBK-T")

            process()(arrived(address = "AX-HDFCBK-T"))

            assertThat(messages.markedSeen).isEmpty()
        }

    @Test
    fun `a seen flag that cannot be written costs the flag, not the message`() =
        runTest {
            messages.markSeenFailure = IllegalStateException("provider refused")

            process()(arrived())

            // The message is stored and the user has been notified. The only
            // cost of this failing is that Android may add a notification of
            // its own, which is not worth losing either of those over.
            assertThat(notifier.shown).hasSize(1)
            assertThat(failures.single().first).isEqualTo("markSeen")
        }

    /**
     * TC-BLK-01 and TC-UC-04. The message is in the provider -- blocking hides a
     * sender, it does not throw their messages away, and FR-M12 says so -- and
     * the user is not told.
     */
    @Test
    fun `a blocked sender's message is stored and never notified`() =
        runTest {
            blocked.blockAddress("AX-HDFCBK-T")

            process()(arrived(address = "AX-HDFCBK-T", body = "FLAT 60% OFF"))

            assertThat(messages.inserted).hasSize(1)
            assertThat(messages.inserted.single().body).isEqualTo("FLAT 60% OFF")
            assertThat(notifier.shown).isEmpty()
            assertThat(failures).isEmpty()
        }

    /**
     * `seen` is set for a blocked message too. The one notification FR-M12 has
     * to prevent is this app's, but some Android versions post their own for an
     * unseen row (docs/10 §4), which would undo the block on exactly those
     * phones.
     */
    @Test
    fun `a blocked sender's message is marked seen`() =
        runTest {
            blocked.blockAddress("AX-HDFCBK-T")

            process()(arrived(address = "AX-HDFCBK-T"))

            assertThat(messages.markedSeen).containsExactly(messages.nextId - 1)
        }

    /** TC-BLK-02: one brand, two operator routes, one blocked sender. */
    @Test
    fun `blocking one operator route blocks the brand's other routes`() =
        runTest {
            blocked.blockAddress("AX-HDFCBK-T")

            process()(arrived(address = "VM-HDFCBK-T"))

            assertThat(messages.inserted).hasSize(1)
            assertThat(notifier.shown).isEmpty()
        }

    /**
     * TC-BLK-03. `987654` is a legal registered brand -- a DLT brand may be
     * digits -- and reads like part of the blocked number. It is a different
     * sender, and the bank it belongs to still has to get through.
     */
    @Test
    fun `blocking a number does not block a DLT sender whose brand is those digits`() =
        runTest {
            blocked.blockAddress("+919876543210")

            process()(arrived(address = "AD-987654-P", body = "Rs.2,499.00 debited from a/c XX1234"))

            assertThat(notifier.shown).hasSize(1)
        }

    @Test
    fun `a sender nobody blocked is notified`() =
        runTest {
            blocked.blockAddress("JD-SWIGGY-P")

            process()(arrived(address = "AX-HDFCBK-T"))

            assertThat(notifier.shown).hasSize(1)
        }

    /**
     * The address as it arrived, not a normalised copy of it: whoever the
     * provider says the message is from is who the block is about, and asking
     * about anything else is how a block stops matching the sender it was made
     * for.
     */
    @Test
    fun `the block is asked about the sender the message arrived from`() =
        runTest {
            process()(arrived(address = "  vm-airtel-s  "))

            assertThat(blocked.asked)
                .containsExactly(SenderParser.blockKey("  vm-airtel-s  "))
        }

    private fun arrived(
        address: String = "AX-HDFCBK-T",
        body: String = "123456 is your OTP",
    ) = IncomingSms(
        address = address,
        body = body,
        sentAt = SENT_AT,
        receivedAt = SENT_AT + 1_200L,
    )

    private companion object {
        const val SENT_AT = 1_700_000_000_000L
    }
}
