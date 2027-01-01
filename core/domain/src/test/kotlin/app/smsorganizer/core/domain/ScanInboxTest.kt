package app.smsorganizer.core.domain

import app.smsorganizer.core.classifier.CLASSIFIER_VERSION
import app.smsorganizer.core.classifier.Classifier
import app.smsorganizer.core.classifier.SenderParser
import app.smsorganizer.core.model.Category
import app.smsorganizer.core.model.Classification
import app.smsorganizer.core.model.Contact
import app.smsorganizer.core.model.Conversation
import app.smsorganizer.core.model.Message
import app.smsorganizer.core.model.MessageBox
import app.smsorganizer.core.model.MessageKind
import app.smsorganizer.core.model.MessageRef
import app.smsorganizer.core.model.MmsWaiting
import app.smsorganizer.core.model.Reason
import app.smsorganizer.core.model.ScanState
import app.smsorganizer.core.model.SmsInput
import app.smsorganizer.core.testing.FakeContactRepository
import app.smsorganizer.core.testing.FakeLabelRepository
import app.smsorganizer.core.testing.FakeMessageRepository
import app.smsorganizer.core.testing.FakeScanStateRepository
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

/**
 * TC-UC-08 and TC-UC-09, and the rest of what `ScanInbox` promises (docs/07
 * §3.11, step 2.2). The classifier is the real one: what is being checked is
 * what the scan *does* with a verdict, and a stub would let a test agree with
 * a scan that wrote the wrong one.
 */
class ScanInboxTest {
    private val messages = FakeMessageRepository()
    private val labels = FakeLabelRepository()
    private val state = FakeScanStateRepository()
    private val failures = mutableListOf<Pair<String, Throwable>>()

    private fun scan(
        batch: Int = 2,
        contacts: FakeContactRepository = FakeContactRepository(),
        classify: (SmsInput) -> Classification = Classifier()::classify,
        source: MessageRepository = messages,
    ) = ScanInbox(
        messages = source,
        contacts = contacts,
        classify = classify,
        labels = labels,
        scanState = state,
        now = { NOW },
        reportFailure = { stage, failure -> failures += stage to failure },
        batchSize = batch,
    )

    @Test
    fun `every received message of both tables is labelled once, as itself`() =
        runTest {
            messages.pageable +=
                listOf(
                    received(1, address = "AX-HDFCBK-T", body = "123456 is your OTP", thread = 7, at = 1_000),
                    received(1, MessageKind.MMS, address = "VM-SWIGGY-P", body = "50% off", thread = 8, at = 2_000),
                )

            scan()()

            val byRef = labels.saved.associateBy { it.message }
            val sms = byRef.getValue(MessageRef(1, MessageKind.SMS))
            val mms = byRef.getValue(MessageRef(1, MessageKind.MMS))
            assertThat(labels.saved).hasSize(2)
            assertThat(sms.threadId).isEqualTo(7)
            assertThat(sms.sender).isEqualTo(SenderParser.blockKey("AX-HDFCBK-T"))
            assertThat(sms.classification.otp).isEqualTo("123456")
            assertThat(sms.classifierVersion).isEqualTo(CLASSIFIER_VERSION)
            assertThat(sms.classifiedAt).isEqualTo(NOW)
            assertThat(mms.threadId).isEqualTo(8)
            assertThat(mms.classification.category).isEqualTo(Category.PROMOTIONAL)
            assertThat(labels.writeDates).containsExactly(1_000L, 2_000L)
        }

    @Test
    fun `a sent message and a waiting mms get no label and the checkpoint still passes them`() =
        runTest {
            messages.pageable +=
                listOf(
                    received(1),
                    received(2).copy(box = MessageBox.SENT),
                    received(3).copy(waiting = MmsWaiting()),
                )

            scan(batch = 10)()

            assertThat(labels.saved.map { it.message.id }).containsExactly(1L)
            assertThat(state.saved.first().lastSmsId).isEqualTo(3)
        }

    @Test
    fun `a page is written in one transaction and the checkpoint moves after it`() =
        runTest {
            messages.pageable += (1L..5L).map { received(it) }

            scan(batch = 2)()

            assertThat(labels.batches).isEqualTo(3)
            assertThat(state.saved.map { it.lastSmsId to it.completedAt }.take(3))
                .containsExactly(2L to null, 4L to null, 5L to null)
                .inOrder()
            assertThat(messages.pageCalls.filter { it.first == MessageKind.SMS }.map { it.second })
                .containsExactly(0L, 2L, 4L, 5L)
                .inOrder()
        }

    @Test
    fun `the two tables have their own checkpoints`() =
        runTest {
            messages.pageable += listOf(received(10), received(3, MessageKind.MMS))
            // A scan that cannot find the end of a table must fail this test, not hang it.
            messages.onPage = { call -> check(call < RUNAWAY) { "the scan did not stop" } }

            scan(batch = 10)()

            val mid = state.saved.first { it.lastSmsId == 10L }
            assertThat(mid.lastMmsId).isEqualTo(0)
            val end = state.saved.last { it.completedAt != null }
            assertThat(end.lastSmsId to end.lastMmsId).isEqualTo(10L to 3L)
        }

    @Test
    fun `a page that does not move past the checkpoint ends the scan instead of repeating it`() =
        runTest {
            var calls = 0
            // A provider that ignores the checkpoint and always answers with row 10.
            val stuck =
                object : MessageRepository by messages {
                    override suspend fun page(
                        kind: MessageKind,
                        afterId: Long,
                        limit: Int,
                    ): List<Message> {
                        check(++calls < RUNAWAY) { "the scan did not stop" }
                        return if (kind == MessageKind.SMS) listOf(received(10)) else emptyList()
                    }
                }

            val thrown = runCatching { scan(source = stuck)() }

            assertThat(thrown.exceptionOrNull()).hasMessageThat().contains("did not move past")
        }

    @Test
    fun `a scan that dies at batch 3 resumes there and labels nothing twice`() =
        runTest {
            messages.pageable += (1L..8L).map { received(it) }
            // The third SMS page is the fourth page call? No: pages 1 and 2 are
            // calls 1 and 2; die on call 3.
            messages.onPage = { call -> if (call == 3) error("process died") }

            runCatching { scan(batch = 2)() }
            assertThat(state.current!!.lastSmsId).isEqualTo(4)
            assertThat(state.current!!.completedAt).isNull()
            assertThat(labels.saved).hasSize(4)

            messages.onPage = {}
            messages.pageCalls.clear()
            scan(batch = 2)()

            assertThat(messages.pageCalls.first().second).isEqualTo(4L)
            assertThat(labels.saved.map { it.message.id }).containsExactly(1L, 2L, 3L, 4L, 5L, 6L, 7L, 8L)
            assertThat(labels.saveCalls).isEqualTo(8)
            assertThat(state.current!!.completedAt).isEqualTo(NOW)
        }

    @Test
    fun `a completed scan with today's rules does nothing`() =
        runTest {
            state.current = ScanState(5, 0, CLASSIFIER_VERSION, completedAt = 9)
            messages.pageable += received(6)

            assertThat(scan().isNeeded()).isFalse()
            scan()()

            assertThat(messages.pageCalls).isEmpty()
            assertThat(labels.saved).isEmpty()
        }

    @Test
    fun `a scan is needed when none completed, none ran, or the rules changed`() =
        runTest {
            assertThat(scan().isNeeded()).isTrue()

            state.current = ScanState(5, 0, CLASSIFIER_VERSION, completedAt = null)
            assertThat(scan().isNeeded()).isTrue()

            state.current = ScanState(5, 0, CLASSIFIER_VERSION - 1, completedAt = 9)
            assertThat(scan().isNeeded()).isTrue()
        }

    /** TC-UC-09. */
    @Test
    fun `a rules change rescans from the start and replaces the old labels`() =
        runTest {
            state.current = ScanState(100, 100, CLASSIFIER_VERSION - 1, completedAt = 9)
            messages.pageable += received(1, address = "AX-HDFCBK-T", body = "123456 is your OTP")
            labels.save(
                app.smsorganizer.core.model.MessageLabel(
                    message = MessageRef(1, MessageKind.SMS),
                    threadId = 1,
                    sender = SenderParser.blockKey("AX-HDFCBK-T"),
                    classification = Classification(Category.PROMOTIONAL, Reason.CONTENT, 0.1f),
                    classifierVersion = CLASSIFIER_VERSION - 1,
                    classifiedAt = 1,
                ),
                messageDate = 1,
            )

            scan()()

            assertThat(messages.pageCalls.first().second).isEqualTo(0L)
            val label = labels.saved.single()
            assertThat(label.classification.category).isEqualTo(Category.TRANSACTIONAL)
            assertThat(label.classifierVersion).isEqualTo(CLASSIFIER_VERSION)
            assertThat(state.current!!.classifierVersion).isEqualTo(CLASSIFIER_VERSION)
        }

    /**
     * ADR-0029: agent ids were once labelled as people's. The state is the literal version 1 that shipped, not
     * `CLASSIFIER_VERSION - 1`, so forgetting to raise the version leaves it "current" and this fails.
     */
    @Test
    fun `a label stored before agents were recognised is replaced by the next scan`() =
        runTest {
            val agent = "example_bank_ltd_ab12cd34_agent@rbm.goog"
            state.current = ScanState(100, 100, 1, completedAt = 9)
            messages.pageable +=
                received(1, kind = MessageKind.MMS, address = agent, body = "Rs 2,500 debited from a/c XX1234")
            labels.save(
                app.smsorganizer.core.model.MessageLabel(
                    message = MessageRef(1, MessageKind.MMS),
                    threadId = 1,
                    sender = SenderParser.blockKey(agent),
                    classification = Classification(Category.PERSONAL, Reason.DEFAULT, 0.5f),
                    classifierVersion = 1,
                    classifiedAt = 1,
                ),
                messageDate = 1,
            )

            assertThat(scan().isNeeded()).isTrue()
            scan()()

            assertThat(
                labels.saved
                    .single()
                    .classification.category,
            ).isEqualTo(Category.TRANSACTIONAL)
        }

    /**
     * ADR-0039 (step 2.8m): a number's promotion was once filed under Personal. The state is the literal version 2 that
     * shipped, not `CLASSIFIER_VERSION - 1`, so forgetting to raise the version leaves it "current" and this fails.
     */
    @Test
    fun `a numeric sender's label stored before its text was read is replaced by the next scan`() =
        runTest {
            val number = "51234567"
            state.current = ScanState(100, 100, 2, completedAt = 9)
            messages.pageable += received(1, address = number, body = "Flat off on everything today, shop now")
            labels.save(
                app.smsorganizer.core.model.MessageLabel(
                    message = MessageRef(1, MessageKind.SMS),
                    threadId = 1,
                    sender = SenderParser.blockKey(number),
                    classification = Classification(Category.PERSONAL, Reason.PHONE_NUMBER, 0.9f),
                    classifierVersion = 2,
                    classifiedAt = 1,
                ),
                messageDate = 1,
            )

            assertThat(scan().isNeeded()).isTrue()
            scan()()

            val relabelled = labels.saved.single().classification
            assertThat(relabelled.category).isEqualTo(Category.PROMOTIONAL)
            assertThat(relabelled.reason).isEqualTo(Reason.NUMBER_CONTENT)
        }

    /** TC-UC-09's other half: the user's own verdict is kept. */
    @Test
    fun `a sender the user moved is labelled as the user chose, and a stored user verdict stays`() =
        runTest {
            val hdfc = SenderParser.blockKey("AX-HDFCBK-T")
            labels.overrides[hdfc] = Category.PROMOTIONAL
            messages.pageable +=
                listOf(
                    received(1, address = "AX-HDFCBK-T", body = "123456 is your OTP"),
                    received(2, address = "VM-HDFCBK-T", body = "Rs 5 debited"),
                )

            scan()()

            assertThat(labels.saved.map { it.classification.category to it.classification.reason })
                .containsExactly(
                    Category.PROMOTIONAL to Reason.USER_OVERRIDE,
                    Category.PROMOTIONAL to Reason.USER_OVERRIDE,
                )
        }

    @Test
    fun `a sender's override and a contact lookup are asked once each, not once per message`() =
        runTest {
            val contacts = FakeContactRepository(mapOf("+919876543210" to Contact("Asha")))
            messages.pageable +=
                (1L..4L).map { received(it, address = "+919876543210", body = "hello") } +
                (5L..6L).map { received(it, address = "AX-HDFCBK-T", body = "Rs 5 debited") }

            scan(batch = 3, contacts = contacts)()

            assertThat(labels.askedAbout).hasSize(2)
            assertThat(contacts.lookups).containsExactly("+919876543210", "AX-HDFCBK-T")
            assertThat(
                labels.saved
                    .first { it.message.id == 1L }
                    .classification.reason,
            ).isEqualTo(Reason.CONTACT)
        }

    @Test
    fun `a message the classifier cannot read is skipped and reported, and the scan finishes`() =
        runTest {
            messages.pageable += listOf(received(1, body = "boom"), received(2))
            val classifier = Classifier()

            scan(classify = { input -> if (input.body == "boom") error("bad") else classifier.classify(input) })()

            assertThat(labels.saved.map { it.message.id }).containsExactly(2L)
            assertThat(failures.map { it.first }).containsExactly("classify")
            assertThat(state.current!!.completedAt).isEqualTo(NOW)
        }

    @Test
    fun `a label that cannot be stored ends the scan with the checkpoint where it was`() =
        runTest {
            messages.pageable += (1L..4L).map { received(it) }
            labels.saveFailure = IllegalStateException("database is locked")

            val thrown = runCatching { scan(batch = 2)() }

            assertThat(thrown.exceptionOrNull()).hasMessageThat().isEqualTo("database is locked")
            assertThat(state.saved).isEmpty()
            assertThat(scan().isNeeded()).isTrue()
        }

    @Test
    fun `progress is reported after every page, against the size of the inbox`() =
        runTest {
            messages.pageable += (1L..5L).map { received(it) }
            messages.conversations.value = listOf(Conversation(1, 0, "", messageCount = 5, isRead = true))
            val seen = mutableListOf<ScanProgress>()

            scan(batch = 2)(seen::add)

            assertThat(seen).containsExactly(ScanProgress(2, 5), ScanProgress(4, 5), ScanProgress(5, 5)).inOrder()
        }

    /**
     * TC-SCAN-18 (step 2.32). A scan killed half way and started again used to report from 0 against the **whole**
     * inbox, so it ended at "4 of 8" having done everything it had left: a bar that stops at half. The conversations'
     * count below still says 8 on purpose -- the total must come from what this run has left, not from there.
     */
    @Test
    fun `a resumed scan reports progress against the work it still has`() =
        runTest {
            messages.pageable += (1L..8L).map { received(it) }
            messages.conversations.value = listOf(Conversation(1, 0, "", messageCount = 8, isRead = true))
            messages.onPage = { call -> if (call == 3) error("process died") }
            runCatching { scan(batch = 2)() }
            assertThat(state.current!!.lastSmsId).isEqualTo(4)
            messages.onPage = {}
            val seen = mutableListOf<ScanProgress>()

            scan(batch = 2)(seen::add)

            assertThat(seen).containsExactly(ScanProgress(2, 4), ScanProgress(4, 4)).inOrder()
        }

    /**
     * Both tables, each against **its own** checkpoint. The numbers are not symmetric on purpose: SMS has 2 left and
     * MMS has 2 left (total 4), while the same checkpoints swapped would leave 5 and 0.
     */
    @Test
    fun `the total is every table's rows above that table's own checkpoint`() =
        runTest {
            state.current =
                ScanState(lastSmsId = 4, lastMmsId = 1, classifierVersion = CLASSIFIER_VERSION, completedAt = null)
            messages.pageable += (1L..6L).map { received(it) } + (1L..3L).map { received(it, MessageKind.MMS) }
            val seen = mutableListOf<ScanProgress>()

            scan(batch = 10)(seen::add)

            assertThat(seen).containsExactly(ScanProgress(2, 4), ScanProgress(4, 4)).inOrder()
        }

    @Test
    fun `a fresh scan counts the whole inbox, from zero`() =
        runTest {
            messages.pageable += (1L..3L).map { received(it) } + (1L..2L).map { received(it, MessageKind.MMS) }
            val seen = mutableListOf<ScanProgress>()

            scan(batch = 10)(seen::add)

            assertThat(seen.last()).isEqualTo(ScanProgress(5, 5))
            assertThat(messages.countAboveQueries).containsExactly(MessageKind.SMS to 0L, MessageKind.MMS to 0L)
        }

    /** No total is no bar (`total > 0` is what draws one), and the scan must still do its work. */
    @Test
    fun `a total that cannot be counted draws no bar and does not stop the scan`() =
        runTest {
            messages.pageable += (1L..3L).map { received(it) }
            messages.countFailure = IllegalStateException("provider refused the count")
            val seen = mutableListOf<ScanProgress>()

            scan(batch = 2)(seen::add)

            assertThat(seen.map { it.total }.toSet()).containsExactly(0)
            assertThat(failures.map { it.first }).containsExactly("scanTotal")
            assertThat(labels.saved).hasSize(3)
            assertThat(state.current!!.completedAt).isEqualTo(NOW)
        }

    // Every field of a received message, each defaulted, so a test names only the ones it is about.
    @Suppress("LongParameterList")
    private fun received(
        id: Long,
        kind: MessageKind = MessageKind.SMS,
        address: String = "AX-HDFCBK-T",
        body: String = "Rs 5 debited",
        thread: Long = 1,
        at: Long = id,
    ) = Message(
        id = id,
        threadId = thread,
        address = address,
        body = body,
        timestamp = at,
        box = MessageBox.INBOX,
        isRead = true,
        kind = kind,
    )

    private companion object {
        const val NOW = 1_700_000_005_000L
        const val RUNAWAY = 20
    }
}
