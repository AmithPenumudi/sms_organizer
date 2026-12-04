package app.smsorganizer.core.domain

import app.smsorganizer.core.classifier.Classifier
import app.smsorganizer.core.model.Category
import app.smsorganizer.core.model.Classification
import app.smsorganizer.core.model.Contact
import app.smsorganizer.core.model.IncomingSms
import app.smsorganizer.core.model.Reason
import app.smsorganizer.core.model.SmsInput
import app.smsorganizer.core.testing.FakeContactRepository
import app.smsorganizer.core.testing.FakeMessageRepository
import app.smsorganizer.core.testing.FakeNotifier
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

/**
 * TC-UC-01, TC-UC-02 and the notification half of TC-UC-03 (docs/07 §3.4).
 *
 * The order these assert is the one thing that matters most here: the message is
 * in the provider before anything that can fail has run (`02-architecture.md`
 * §4.1). Every other behaviour in this class is a consequence of that choice.
 */
class ProcessIncomingSmsTest {
    private val messages = FakeMessageRepository()
    private val notifier = FakeNotifier()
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
        reportFailure = { component, failure -> failures += component to failure },
    )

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
