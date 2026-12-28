package app.smsorganizer.core.domain

import app.smsorganizer.core.classifier.Classifier
import app.smsorganizer.core.classifier.SenderParser
import app.smsorganizer.core.model.Category
import app.smsorganizer.core.model.Classification
import app.smsorganizer.core.model.Contact
import app.smsorganizer.core.model.IncomingMms
import app.smsorganizer.core.model.IncomingMmsPart
import app.smsorganizer.core.model.MessageKind
import app.smsorganizer.core.model.Reason
import app.smsorganizer.core.model.SmsInput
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
 * The MMS half of the receive pipeline (step 1.5c-ii): the same order as
 * `ProcessIncomingSmsTest` asserts for an SMS, over a message whose words are in
 * its parts and whose id belongs to a different table.
 *
 * What is worth testing here, beyond that the two agree: a photo has no words to
 * classify on, and `seen` has to be written to the MMS table rather than to
 * whichever SMS happens to share the number.
 */
class ProcessIncomingMmsTest {
    private val messages = FakeMessageRepository()
    private val notifier = FakeNotifier()
    private val blocked = FakeBlockedSenderRepository()
    private val organised = FakeConversationMetaRepository()
    private val labels = FakeLabelRepository()
    private val failures = mutableListOf<Pair<String, Throwable>>()

    @Test
    fun `a downloaded message is stored, then notified once`() =
        runTest {
            process()(downloaded())

            assertThat(messages.insertedMms).hasSize(1)
            val shown = notifier.shown.single()
            assertThat(shown.message.kind).isEqualTo(MessageKind.MMS)
            assertThat(shown.message.body).isEqualTo("look at this")
            assertThat(failures).isEmpty()
        }

    @Test
    fun `the classifier is given the text parts and nothing else`() =
        runTest {
            val seen = mutableListOf<SmsInput>()

            process(classify = { input ->
                seen += input
                Classifier().classify(input)
            })(
                downloaded(
                    subject = "FLAT 60% OFF",
                    parts = listOf(textPart("see you at 7"), imagePart()),
                ),
            )

            // Not the subject: almost no phone sets one, and a subject the
            // sender typed is not the message. Not the photo either -- v1 has
            // nothing that reads words out of an image.
            assertThat(seen.single().body).isEqualTo("see you at 7")
            assertThat(seen.single().address).isEqualTo("+919876500000")
        }

    @Test
    fun `the words of a multi-slide message are joined in order`() =
        runTest {
            val seen = mutableListOf<SmsInput>()

            process(classify = { input ->
                seen += input
                Classifier().classify(input)
            })(downloaded(parts = listOf(textPart("first"), imagePart(), textPart("second"))))

            // The same join the read path does on the way back out of the
            // provider, so the message is not classified on one body and shown
            // with another.
            assertThat(seen.single().body).isEqualTo("first\nsecond")
        }

    @Test
    fun `the layout part is not part of the message`() =
        runTest {
            val seen = mutableListOf<SmsInput>()

            process(classify = { input ->
                seen += input
                Classifier().classify(input)
            })(downloaded(parts = listOf(layoutPart(), textPart("look at this"))))

            // Every phone-built MMS carries a SMIL document, and it is markup.
            // Classified on, it is a body of XML that matches nothing.
            assertThat(seen.single().body).isEqualTo("look at this")
        }

    @Test
    fun `a photo with no caption is classified on its sender alone`() =
        runTest {
            val seen = mutableListOf<SmsInput>()

            process(classify = { input ->
                seen += input
                Classifier().classify(input)
            })(downloaded(parts = listOf(layoutPart(), imagePart())))

            // An empty body is a real answer, not a missing one: there is
            // nothing in a photo to classify. PERSONAL by default is where an
            // unmatched message belongs (docs/05 §2).
            assertThat(seen.single().body).isEmpty()
            assertThat(
                notifier.shown
                    .single()
                    .classification.category,
            ).isEqualTo(Category.PERSONAL)
        }

    @Test
    fun `a saved contact is shown by name, and makes the photo personal`() =
        runTest {
            val contacts = FakeContactRepository(mapOf("+919876500000" to Contact(name = "Asha")))

            process(contacts = contacts)(downloaded())

            assertThat(notifier.shown.single().displayName).isEqualTo("Asha")
            assertThat(
                notifier.shown
                    .single()
                    .classification.reason,
            ).isEqualTo(Reason.CONTACT)
        }

    @Test
    fun `an unsaved sender is shown by the number it came from`() =
        runTest {
            process()(downloaded())

            assertThat(notifier.shown.single().displayName).isEqualTo("+919876500000")
        }

    @Test
    fun `a classifier that throws costs the verdict, not the message`() =
        runTest {
            val boom = IllegalStateException("keyword table is corrupt")

            process(classify = { throw boom })(downloaded())

            assertThat(messages.insertedMms).hasSize(1)
            val shown = notifier.shown.single()
            assertThat(shown.classification.category).isEqualTo(Category.PERSONAL)
            assertThat(shown.classification.confidence).isEqualTo(0f)
            assertThat(failures.single().first).isEqualTo("classify")
        }

    @Test
    fun `a redelivered download is not notified a second time`() =
        runTest {
            messages.duplicateMmsIds = setOf("mid-1@mms.example")

            process()(downloaded())

            // Android redelivers the download result if the receiver dies
            // mid-work. One photo, one alert.
            assertThat(notifier.shown).isEmpty()
            assertThat(messages.markedSeen).isEmpty()
        }

    @Test
    fun `nothing is notified when the message could not be stored`() =
        runTest {
            messages.insertMmsFailure = IllegalStateException("The Telephony provider refused the MMS insert")

            val thrown = runCatching { process()(downloaded()) }.exceptionOrNull()

            // It propagates: the receiver logs it, and a notification for a
            // message that is not in the thread would open a conversation that
            // does not contain it.
            assertThat(thrown).hasMessageThat().contains("refused the MMS insert")
            assertThat(notifier.shown).isEmpty()
        }

    @Test
    fun `a notified message is marked seen in the MMS table`() =
        runTest {
            process()(downloaded())

            // The kind and not just the id: both tables count `_id` from 1, so
            // an id alone would set `seen` on whichever SMS shares the number
            // and leave the photo unseen (docs/04 §3).
            assertThat(messages.markedSeen).containsExactly(messages.nextId - 1)
            assertThat(messages.markedSeenKinds).containsExactly(MessageKind.MMS)
        }

    @Test
    fun `a seen flag that cannot be written costs the flag, not the message`() =
        runTest {
            messages.markSeenFailure = IllegalStateException("provider refused")

            process()(downloaded())

            assertThat(notifier.shown).hasSize(1)
            assertThat(failures.single().first).isEqualTo("markSeen")
        }

    @Test
    fun `the row that stood for the message is retired by the download`() =
        runTest {
            process()(downloaded(), replacing = WAITING_ROW)

            // The row and the message are the same message, and both in the
            // thread is what the hand-off of this id prevents (step 1.5d-i).
            assertThat(messages.replacedWaitingIds).containsExactly(WAITING_ROW)
        }

    @Test
    fun `a download that stood for no row says so`() =
        runTest {
            process()(downloaded())

            // A push that named nobody is fetched without a row, so null is a
            // case the write path has to be told about rather than guess at.
            assertThat(messages.replacedWaitingIds).containsExactly(null)
        }

    @Test
    fun `a message that names no sender is classified on the one the push named`() =
        runTest {
            // `From` is optional in a retrieve-conf, and the row this download
            // replaces has the address in the provider. So what the classifier
            // and the notification see is the *stored* message's sender, not the
            // PDU's -- which is null here.
            messages.waitingSenders[WAITING_ROW] = "+919876500000"
            val seen = mutableListOf<SmsInput>()

            process(classify = { input ->
                seen += input
                Classifier().classify(input)
            })(downloaded(from = null), replacing = WAITING_ROW)

            val shown = notifier.shown.single()
            assertThat(seen.single().address).isEqualTo("+919876500000")
            assertThat(shown.message.address).isEqualTo("+919876500000")
        }

    /**
     * TC-BLK-01 for a message that arrived as a photo. The same line of code as
     * the SMS path's, which is the reason the block is consulted in the tail the
     * two share (`ClassifyAndNotify`) rather than in each of them.
     */
    @Test
    fun `a blocked sender's photo is stored and never notified`() =
        runTest {
            blocked.blockAddress("+919876500000")

            process()(downloaded(from = "+919876500000"))

            assertThat(messages.insertedMms).hasSize(1)
            assertThat(notifier.shown).isEmpty()
            assertThat(failures).isEmpty()
        }

    /**
     * The sender asked about is the one the *stored* row came back with. An MMS
     * carries no address of its own (docs/04 §2) and a carrier may leave `From`
     * out altogether, in which case the waiting row's sender is the address the
     * thread is actually under -- so the PDU's answer is not the one to block on.
     */
    @Test
    fun `the block is asked about the sender the stored message is under`() =
        runTest {
            messages.waitingSenders[WAITING_ROW] = "+919876500000"

            process()(downloaded(from = null), replacing = WAITING_ROW)

            assertThat(blocked.asked).containsExactly(SenderParser.blockKey("+919876500000"))
        }

    @Test
    fun `a downloaded message is labelled as an MMS, from the sender it was stored under`() =
        runTest {
            // A DLT sender, because a plain number is PERSONAL whatever it says
            // and the label's category would then prove nothing about the text.
            process()(
                downloaded(
                    from = "AX-HDFCBK-T",
                    parts = listOf(layoutPart(), textPart("Rs.2,499.00 debited from a/c XX1234")),
                ),
            )

            val label = labels.saved.single()
            assertThat(label.message.kind).isEqualTo(MessageKind.MMS)
            assertThat(label.sender).isEqualTo(SenderParser.blockKey("AX-HDFCBK-T"))
            assertThat(label.classification.category).isEqualTo(Category.TRANSACTIONAL)
            assertThat(label.classifiedAt).isEqualTo(NOW)
        }

    /**
     * **TC-BLK-09** (step 2.20, ADR-0048): a blocked person's group message is
     * announced like anyone else's. A block says "not this person, to me"; a
     * group is a conversation other people are in.
     *
     * Was the red control for this step and failed as predicted against the
     * pre-fix code -- `expected 1, but was 0` notifications -- because
     * `ClassifyAndNotify` asked the block about the sender, and a group
     * message's sender is that person: an incoming MMS is stored under its
     * `FROM` row (`TelephonyMmsDataSource.readAddress`), whoever else is in the
     * thread.
     */
    @Test
    fun `a blocked sender's group message is still notified`() =
        runTest {
            blocked.blockAddress("+919876500000")

            process()(
                downloaded(
                    from = "+919876500000",
                    // Two recipients: `to.size > 1` is this app's own rule for a
                    // group message (`IncomingMms.isGroup`), and the thread the
                    // provider built holds everyone it names.
                    to = listOf("+919000000000", "+919876500001"),
                ),
            )

            assertThat(notifier.shown).hasSize(1)
        }

    /**
     * The other side of TC-BLK-09, and the reason it is not simply "the block
     * stopped working": a blocked sender's **one-to-one** picture message is
     * still stored and still silent. The message is fetched either way -- what
     * the block decides is the announcement, not the data (ADR-0048).
     */
    @Test
    fun `a blocked sender's one-to-one photo is still silent`() =
        runTest {
            blocked.blockAddress("+919876500000")

            process()(downloaded(from = "+919876500000", to = listOf("+919000000000")))

            assertThat(messages.insertedMms).hasSize(1)
            assertThat(notifier.shown).isEmpty()
        }

    /**
     * A group message from somebody nobody blocked is announced, which says the
     * test above is about the block and not about groups being notified twice
     * or not at all.
     */
    @Test
    fun `an unblocked sender's group message is notified`() =
        runTest {
            process()(
                downloaded(from = "+919876500000", to = listOf("+919000000000", "+919876500001")),
            )

            assertThat(notifier.shown).hasSize(1)
        }

    private fun process(
        contacts: FakeContactRepository = FakeContactRepository(),
        classify: (SmsInput) -> Classification = Classifier()::classify,
    ) = ProcessIncomingMms(
        messages = messages,
        contacts = contacts,
        classify = classify,
        labels = labels,
        now = { NOW },
        notifier = notifier,
        blockedSenders = blocked,
        reportFailure = { component, failure -> failures += component to failure },
        organised = organised,
    )

    private fun downloaded(
        from: String? = "+919876500000",
        subject: String? = null,
        parts: List<IncomingMmsPart> = listOf(layoutPart(), textPart("look at this"), imagePart()),
        to: List<String> = listOf("+919000000000"),
    ) = IncomingMms(
        from = from,
        to = to,
        subject = subject,
        parts = parts,
        sentAt = SENT_AT,
        receivedAt = SENT_AT + 4_000L,
        messageId = "mid-1@mms.example",
        transactionId = "txn-1",
        bodyContentType = "application/vnd.wap.multipart.related",
    )

    private fun layoutPart() =
        IncomingMmsPart(
            contentType = "application/smil",
            name = "smil.xml",
            contentId = "<smil>",
            text = "<smil><body><par/></body></smil>",
            data = ByteArray(0),
        )

    private fun textPart(text: String) =
        IncomingMmsPart(
            contentType = "text/plain",
            name = null,
            contentId = null,
            text = text,
            data = ByteArray(0),
        )

    private fun imagePart() =
        IncomingMmsPart(
            contentType = "image/jpeg",
            name = "photo.jpg",
            contentId = "<photo>",
            text = null,
            data = ByteArray(3),
        )

    private companion object {
        const val SENT_AT = 1_796_490_000_000L
        const val NOW = 1_796_490_009_000L

        /** The `_id` of the row that stood for a message while it was being fetched. */
        const val WAITING_ROW = 42L
    }
}
