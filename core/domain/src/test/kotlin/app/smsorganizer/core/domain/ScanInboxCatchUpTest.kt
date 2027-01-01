package app.smsorganizer.core.domain

import app.smsorganizer.core.classifier.CLASSIFIER_VERSION
import app.smsorganizer.core.classifier.Classifier
import app.smsorganizer.core.model.Category
import app.smsorganizer.core.model.Classification
import app.smsorganizer.core.model.Message
import app.smsorganizer.core.model.MessageBox
import app.smsorganizer.core.model.MessageKind
import app.smsorganizer.core.model.MessageLabel
import app.smsorganizer.core.model.MessageRef
import app.smsorganizer.core.model.MmsWaiting
import app.smsorganizer.core.model.Reason
import app.smsorganizer.core.model.ScanState
import app.smsorganizer.core.model.SenderBlockKey
import app.smsorganizer.core.model.SenderBlockKind
import app.smsorganizer.core.testing.FakeContactRepository
import app.smsorganizer.core.testing.FakeLabelRepository
import app.smsorganizer.core.testing.FakeMessageRepository
import app.smsorganizer.core.testing.FakeScanStateRepository
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

/**
 * `ScanInbox.catchUp`: the scan **looks again** (step 2.8d, ADR-0033, TC-SCAN-03 onward).
 *
 * A completed scan used to be the end of it: a message that entered the provider while another app held the SMS role
 * was
 * never labelled, and a conversation that began after the scan had no category at all. These tests are about what a
 * **completed** scan does with ids above its checkpoint. The classifier is the real one, as in `ScanInboxTest`. Every
 * address and body is synthetic.
 */
class ScanInboxCatchUpTest {
    private val messages = FakeMessageRepository()
    private val labels = FakeLabelRepository()
    private val state = FakeScanStateRepository()
    private val failures = mutableListOf<Pair<String, Throwable>>()

    /**
     * [window] is how far below a checkpoint the catch-up looks (step 2.31). Tests of the **forward** half pass 0,
     * which isolates it from the reuse window -- `ScanInboxReusedIdTest` and the steady-state tests below cover the
     * window itself, at its default.
     */
    private fun scan(
        batch: Int = 2,
        window: Int = ScanInbox.REUSE_WINDOW,
    ) = ScanInbox(
        messages = messages,
        contacts = FakeContactRepository(),
        classify = Classifier()::classify,
        labels = labels,
        scanState = state,
        now = { NOW },
        reportFailure = { stage, failure -> failures += stage to failure },
        batchSize = batch,
        reuseWindow = window,
    )

    private fun completed(
        sms: Long,
        mms: Long = 0,
        version: Int = CLASSIFIER_VERSION,
        at: Long? = COMPLETED_AT,
    ) = ScanState(lastSmsId = sms, lastMmsId = mms, classifierVersion = version, completedAt = at)

    // ---- TC-SCAN-03: what is above the checkpoint is labelled, and the checkpoint moves ----

    @Test
    fun `a message above the checkpoint of a completed scan is labelled and the checkpoint moves past it`() =
        runTest {
            state.current = completed(sms = 5)
            messages.pageable +=
                listOf(received(5), received(6, body = "Rs 500 debited"), received(7, body = "Rs 9 debited"))

            val passed = scan(window = 0).catchUp()

            assertThat(passed).isEqualTo(2)
            assertThat(labels.saved.map { it.message.id }).containsExactly(6L, 7L)
            assertThat(state.current!!.lastSmsId).isEqualTo(7)
        }

    /**
     * The cursor starts [WINDOW] ids under the checkpoint and not at the start of the table (step 2.31; before it, at
     * the checkpoint). Every message below the checkpoint here has the label a scan gave it, so reading them again
     * writes nothing: the only new label is the one above.
     */
    @Test
    fun `it reads from a window under the checkpoint and never from the start`() =
        runTest {
            state.current = completed(sms = 100, mms = 40)
            val below = (1L..100L).map { received(it) }
            below.forEach { labels.save(label(it.id), messageDate = it.timestamp) }
            messages.pageable += below + received(101)

            scan(window = WINDOW).catchUp()

            assertThat(messages.pageCalls.first { it.first == MessageKind.SMS }.second).isEqualTo(100L - WINDOW)
            assertThat(messages.pageCalls.first { it.first == MessageKind.MMS }.second).isEqualTo(40L - WINDOW)
            assertThat(labels.saved.map { it.message.id }.toSet()).isEqualTo((1L..101L).toSet())
        }

    /** One checkpoint per table: SMS and MMS ids count from 1 separately, so each is compared with its own. */
    @Test
    fun `each table is read above its own checkpoint`() =
        runTest {
            state.current = completed(sms = 100, mms = 5)
            messages.pageable +=
                listOf(
                    received(50), // an SMS below its checkpoint: not read
                    received(7, MessageKind.MMS), // an MMS above its own, though below the SMS one
                    received(101),
                )

            scan(window = WINDOW).catchUp()

            assertThat(labels.saved.map { it.message }).containsExactly(
                MessageRef(7, MessageKind.MMS),
                MessageRef(101, MessageKind.SMS),
            )
            assertThat(state.current!!.lastSmsId).isEqualTo(101)
            assertThat(state.current!!.lastMmsId).isEqualTo(7)
        }

    /** Pages: a count just over the batch size must still get its last, short page. */
    @Test
    fun `every page is read, the last short one included`() =
        runTest {
            state.current = completed(sms = 0)
            messages.pageable += (1L..5L).map { received(it) }

            val passed = scan(batch = 2).catchUp()

            assertThat(passed).isEqualTo(5)
            assertThat(labels.saved.map { it.message.id }).containsExactly(1L, 2L, 3L, 4L, 5L)
            assertThat(state.current!!.lastSmsId).isEqualTo(5)
        }

    // ---- TC-SCAN-04: it never un-completes a scan, and it is only for a complete one ----

    @Test
    fun `the scan stays completed, at the time it completed`() =
        runTest {
            state.current = completed(sms = 5)
            messages.pageable += received(6)

            scan().catchUp()

            assertThat(state.current!!.completedAt).isEqualTo(COMPLETED_AT)
            assertThat(state.saved.map { it.completedAt }.distinct()).containsExactly(COMPLETED_AT)
            assertThat(scan().isNeeded()).isFalse()
        }

    @Test
    fun `an unfinished scan is not caught up, it is the scan's job`() =
        runTest {
            state.current = completed(sms = 5, at = null)
            messages.pageable += received(6)

            val passed = scan().catchUp()

            assertThat(passed).isEqualTo(0)
            assertThat(messages.pageCalls).isEmpty()
            assertThat(labels.saved).isEmpty()
        }

    @Test
    fun `a scan from older rules is not caught up, it is rescanned`() =
        runTest {
            state.current = completed(sms = 5, version = CLASSIFIER_VERSION - 1)
            messages.pageable += received(6)

            val passed = scan().catchUp()

            assertThat(passed).isEqualTo(0)
            assertThat(messages.pageCalls).isEmpty()
            assertThat(labels.saved).isEmpty()
        }

    @Test
    fun `with no scan state at all nothing is read`() =
        runTest {
            messages.pageable += received(6)

            assertThat(scan().catchUp()).isEqualTo(0)
            assertThat(messages.pageCalls).isEmpty()
            assertThat(state.saved).isEmpty()
        }

    // ---- TC-SCAN-05: nothing new is nothing done, and doing it twice is doing it once ----

    @Test
    fun `with nothing above the checkpoint it writes nothing`() =
        runTest {
            state.current = completed(sms = 5)
            // A steady state: the message at the checkpoint has the label the scan gave it. One that has none is the
            // reused-id case, which `ScanInboxReusedIdTest` covers.
            labels.save(label(5), messageDate = 5)
            messages.pageable += received(5)
            val writesBefore = labels.saveCalls

            val passed = scan().catchUp()

            assertThat(passed).isEqualTo(0)
            assertThat(labels.saveCalls).isEqualTo(writesBefore)
            assertThat(state.saved).isEmpty()
            // The whole of what a launch costs the provider: per table, one read of the window under the checkpoint and
            // the empty read above it that ends the table. Before step 2.31 it was the empty read alone. A table with
            // nothing in its window (the MMS one here) costs the empty read only.
            assertThat(messages.pageCalls)
                .containsExactly(
                    Triple(MessageKind.SMS, 0L, 2),
                    Triple(MessageKind.SMS, 5L, 2),
                    Triple(MessageKind.MMS, 0L, 2),
                ).inOrder()
        }

    @Test
    fun `a second run finds nothing`() =
        runTest {
            state.current = completed(sms = 5)
            messages.pageable += listOf(received(6), received(7))
            val scan = scan()

            assertThat(scan.catchUp()).isEqualTo(2)
            assertThat(scan.catchUp()).isEqualTo(0)
        }

    // ---- TC-SCAN-06: sent, waiting, and what is already there ----

    @Test
    fun `a sent message and a waiting MMS pass the checkpoint without a label`() =
        runTest {
            state.current = completed(sms = 5)
            messages.pageable +=
                listOf(
                    received(6).copy(box = MessageBox.SENT),
                    received(7),
                    received(8, MessageKind.MMS).copy(waiting = MmsWaiting()),
                )

            scan(window = 0).catchUp()

            assertThat(labels.saved.map { it.message.id }).containsExactly(7L)
            assertThat(state.current!!.lastSmsId).isEqualTo(7)
            assertThat(state.current!!.lastMmsId).isEqualTo(8)
        }

    /** It deletes nothing and leaves a label that is already there alone: only ids above the checkpoint are touched. */
    @Test
    fun `labels already stored are untouched`() =
        runTest {
            state.current = completed(sms = 5)
            val existing = label(3)
            labels.save(existing, messageDate = 3)
            messages.pageable += listOf(received(3), received(6))

            scan().catchUp()

            assertThat(labels.saved.map { it.message.id }).containsExactly(3L, 6L)
            assertThat(labels.saved.first { it.message.id == 3L }).isEqualTo(existing)
        }

    // ---- TC-SCAN-07: resumable, and it fails the way the scan does ----

    @Test
    fun `a failure to store ends it with the checkpoint where it was and the next run resumes`() =
        runTest {
            state.current = completed(sms = 0)
            messages.pageable += (1L..4L).map { received(it) }
            var pages = 0
            messages.onPage = { if (++pages == 2) labels.saveFailure = IllegalStateException("database is locked") }

            val thrown = runCatching { scan(batch = 2, window = 0).catchUp() }

            assertThat(thrown.exceptionOrNull()).hasMessageThat().isEqualTo("database is locked")
            assertThat(state.current!!.lastSmsId).isEqualTo(2)
            labels.saveFailure = null
            messages.pageCalls.clear()

            assertThat(scan(batch = 2, window = 0).catchUp()).isEqualTo(2)
            assertThat(messages.pageCalls.first { it.first == MessageKind.SMS }.second).isEqualTo(2)
            assertThat(state.current!!.lastSmsId).isEqualTo(4)
        }

    @Test
    fun `a provider that cannot be read ends it with nothing written and the checkpoint where it was`() =
        runTest {
            state.current = completed(sms = 5)
            messages.onPage = { throw SecurityException("no role") }

            val thrown = runCatching { scan().catchUp() }

            assertThat(thrown.exceptionOrNull()).isInstanceOf(SecurityException::class.java)
            assertThat(labels.saved).isEmpty()
            assertThat(state.saved).isEmpty()
            assertThat(state.current).isEqualTo(completed(sms = 5))
        }

    /** A message the classifier cannot read is left without a label and reported, like everywhere else (TC-UC-02). */
    @Test
    fun `a message the classifier cannot read does not stop the others`() =
        runTest {
            state.current = completed(sms = 5)
            messages.pageable += listOf(received(6, body = "boom"), received(7))
            val real = Classifier()
            val scan =
                ScanInbox(
                    messages,
                    FakeContactRepository(),
                    { input -> if (input.body == "boom") error("bad") else real.classify(input) },
                    labels,
                    state,
                    { NOW },
                    { stage, failure -> failures += stage to failure },
                    2,
                )

            scan.catchUp()

            assertThat(labels.saved.map { it.message.id }).containsExactly(7L)
            assertThat(failures.map { it.first }).containsExactly("classify")
            assertThat(state.current!!.lastSmsId).isEqualTo(7)
        }

    // ---- TC-SCAN-08: the user's choice is applied, as a scan applies it ----

    @Test
    fun `a sender the user moved is labelled as the user chose`() =
        runTest {
            state.current = completed(sms = 5)
            labels.overrides[SenderBlockKey(SenderBlockKind.BRAND, "HDFCBK")] = Category.PROMOTIONAL
            messages.pageable += received(6, address = "AX-HDFCBK-T", body = "123456 is your OTP")

            scan().catchUp()

            val label = labels.saved.single()
            assertThat(label.classification.category).isEqualTo(Category.PROMOTIONAL)
            assertThat(label.classification.reason).isEqualTo(Reason.USER_OVERRIDE)
        }

    private fun label(id: Long) =
        MessageLabel(
            message = MessageRef(id, MessageKind.SMS),
            threadId = 1,
            sender = SenderBlockKey(SenderBlockKind.BRAND, "HDFCBK"),
            classification = Classification(Category.PROMOTIONAL, Reason.CONTENT, 0.1f),
            classifierVersion = CLASSIFIER_VERSION,
            classifiedAt = LABELLED_AT,
        )

    private fun received(
        id: Long,
        kind: MessageKind = MessageKind.SMS,
        address: String = "AX-HDFCBK-T",
        body: String = "Rs 5 debited",
    ) = Message(
        id = id,
        threadId = 1,
        address = address,
        body = body,
        timestamp = id,
        box = MessageBox.INBOX,
        isRead = true,
        kind = kind,
    )

    private companion object {
        const val NOW = 1_700_000_005_000L
        const val COMPLETED_AT = 1_699_000_000_000L

        /** After every message date in this file, which is its id: a label no older than the message it is for. */
        const val LABELLED_AT = 1_000L

        const val WINDOW = 10
    }
}
