package app.smsorganizer.core.domain

import app.smsorganizer.core.classifier.CLASSIFIER_VERSION
import app.smsorganizer.core.classifier.Classifier
import app.smsorganizer.core.model.Category
import app.smsorganizer.core.model.Classification
import app.smsorganizer.core.model.LabelRef
import app.smsorganizer.core.model.Message
import app.smsorganizer.core.model.MessageBox
import app.smsorganizer.core.model.MessageKind
import app.smsorganizer.core.model.MessageLabel
import app.smsorganizer.core.model.MessageRef
import app.smsorganizer.core.model.Reason
import app.smsorganizer.core.model.ScanState
import app.smsorganizer.core.model.SenderBlockKey
import app.smsorganizer.core.model.SenderBlockKind
import app.smsorganizer.core.testing.FakeContactRepository
import app.smsorganizer.core.testing.FakeLabelMaintenance
import app.smsorganizer.core.testing.FakeLabelRepository
import app.smsorganizer.core.testing.FakeMessageRepository
import app.smsorganizer.core.testing.FakeScanStateRepository
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

/**
 * The rebuild and the scan that follows it, together (step 2.8f, ADR-0034, TC-SCAN-15). The property that decides why
 * the rebuild
 * deletes **everything** and not only what a pass fails to rewrite: **a message whose classification fails during the
 * rebuild
 * ends with no label, never with a stale or wrong one.** A sweep that kept whatever the pass did not rewrite would keep
 * the
 * old, wrong label of exactly the messages whose rebuild failed, which is the worst selection there is.
 */
class RebuildThenScanTest {
    private val messages = FakeMessageRepository()
    private val maintenance = FakeLabelMaintenance()
    private val labels = FakeLabelRepository()
    private val state = FakeScanStateRepository(ScanState(100, 100, CLASSIFIER_VERSION, completedAt = 5))
    private val failures = mutableListOf<Pair<String, Throwable>>()

    private val rebuild =
        object : LabelRebuild {
            override suspend fun discardLabelsAndRestartScan(classifierVersion: Int) {
                labels.discardAll()
                maintenance.labels.clear()
                state.current = ScanState(0, 0, classifierVersion, completedAt = null)
            }
        }

    private fun message(
        id: Long,
        thread: Long,
        body: String,
    ) = Message(
        id = id,
        threadId = thread,
        address = "AX-HDFCBK-T",
        body = body,
        timestamp = id,
        box = MessageBox.INBOX,
        isRead = true,
        kind = MessageKind.SMS,
    )

    @Test
    fun `a message that fails to classify after a rebuild has no label, not its old one`() =
        runTest {
            // Before the restore: ids 1..4 were labelled as promotional, filed under threads 1..4.
            for (id in 1L..4L) {
                labels.save(staleLabel(id), messageDate = id)
                maintenance.labels += LabelRef(MessageRef(id, MessageKind.SMS), threadId = id)
            }
            // After it: the same ids belong to other messages in other threads, and one of them cannot be classified.
            messages.pageable +=
                listOf(
                    message(1, 501, "Rs 5 debited"),
                    message(2, 502, "Rs 6 debited"),
                    message(3, 503, "boom"),
                    message(4, 504, "Rs 8 debited"),
                )

            val restore = RebuildAfterRestore(messages, maintenance, state, rebuild)()
            assertThat(restore.outcome).isEqualTo(RebuildAfterRestore.Outcome.REBUILT)
            val real = Classifier()
            ScanInbox(
                messages = messages,
                contacts = FakeContactRepository(),
                classify = { input -> if (input.body == "boom") error("bad") else real.classify(input) },
                labels = labels,
                scanState = state,
                now = { 1 },
                reportFailure = { stage, failure -> failures += stage to failure },
                batchSize = 10,
            )()

            val byId = labels.saved.associateBy { it.message.id }
            assertThat(byId.keys).containsExactly(1L, 2L, 4L)
            assertThat(byId[3L]).isNull()
            assertThat(byId.values.map { it.classification.category }.toSet()).containsExactly(Category.TRANSACTIONAL)
            assertThat(failures.map { it.first }).containsExactly("classify")
            assertThat(state.current!!.completedAt).isNotNull()
        }

    private fun staleLabel(id: Long) =
        MessageLabel(
            message = MessageRef(id, MessageKind.SMS),
            threadId = id,
            sender = SenderBlockKey(SenderBlockKind.BRAND, "OLDBRAND"),
            classification = Classification(Category.PROMOTIONAL, Reason.CONTENT, 0.9f),
            classifierVersion = CLASSIFIER_VERSION,
            classifiedAt = 0,
        )
}
