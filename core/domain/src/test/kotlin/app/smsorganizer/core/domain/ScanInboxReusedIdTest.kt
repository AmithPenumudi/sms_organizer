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
 * TC-SCAN-17 (step 2.31): the catch-up does not rest on `content://sms` ids only ever going up.
 *
 * Observed on an API 34 emulator on 2026-12-30 (docs/07 row 2.8d-a): the provider **reuses** an id after a delete, so a
 * message that arrives on one *below* a completed scan's checkpoint was never looked at and kept the default label.
 * That observation is the emulator's and no Pixel has confirmed it.
 *
 * Every test sets up the same world: the scan completed with its checkpoint at [CHECKPOINT]; the newest message was
 * deleted by another app, and a different, newer one then took its id. The **control** is the message on the next fresh
 * id above it, which the catch-up always saw. Every address and body is synthetic.
 */
class ScanInboxReusedIdTest {
    private val messages = FakeMessageRepository()
    private val labels = FakeLabelRepository()
    private val state = FakeScanStateRepository()

    private fun scan(window: Int = ScanInbox.REUSE_WINDOW) =
        ScanInbox(
            messages = messages,
            contacts = FakeContactRepository(),
            classify = Classifier()::classify,
            labels = labels,
            scanState = state,
            now = { NOW },
            reportFailure = { _, _ -> },
            batchSize = 2,
            reuseWindow = window,
        )

    @Test
    fun `a message on a reused id below the checkpoint is labelled, as the fresh one above it is`() =
        runTest {
            state.current = completed()
            messages.pageable += listOf(transactional(CHECKPOINT), transactional(CHECKPOINT + 1))

            scan().catchUp()

            assertThat(labels.saved.map { it.message.id }).containsExactly(CHECKPOINT, CHECKPOINT + 1)
            val reused = labels.saved.first { it.message.id == CHECKPOINT }
            // The default a never-looked-at message keeps is PERSONAL; the body says otherwise.
            assertThat(reused.classification.category).isEqualTo(Category.TRANSACTIONAL)
        }

    /**
     * The other way a reused id arrives: the message that held it was deleted by another app, so **its label is still
     * stored** and belongs to a message that no longer exists. Only the label's age gives it away: it was written
     * before the message it now sits against arrived.
     */
    @Test
    fun `a label older than the message it sits against is replaced`() =
        runTest {
            state.current = completed()
            labels.save(staleLabel(CHECKPOINT, classifiedAt = PREDECESSOR_LABELLED_AT), messageDate = 1)
            messages.pageable += transactional(CHECKPOINT, arrivedAt = ARRIVED_AT)

            scan().catchUp()

            val now = labels.saved.single { it.message.id == CHECKPOINT }
            assertThat(now.classification.category).isEqualTo(Category.TRANSACTIONAL)
            assertThat(now.classifiedAt).isEqualTo(NOW)
        }

    @Test
    fun `a label at least as new as its message is left alone`() =
        runTest {
            state.current = completed()
            val current = staleLabel(CHECKPOINT, classifiedAt = ARRIVED_AT)
            labels.save(current, messageDate = 1)
            messages.pageable += transactional(CHECKPOINT, arrivedAt = ARRIVED_AT)
            val writesBefore = labels.saveCalls

            scan().catchUp()

            assertThat(labels.saveCalls).isEqualTo(writesBefore)
            assertThat(labels.saved.single()).isEqualTo(current)
        }

    /**
     * The newest messages were deleted and nothing took their ids yet, so the top of the table is *under* the
     * checkpoint. The checkpoint stays: a fixture whose top message sat at the checkpoint could not tell staying from
     * being set to where the read ended.
     */
    @Test
    fun `looking below the checkpoint never moves it back`() =
        runTest {
            state.current = completed()
            messages.pageable += transactional(CHECKPOINT - 2)
            labels.save(staleLabel(CHECKPOINT - 2, classifiedAt = ARRIVED_AT), messageDate = 1)

            scan().catchUp()

            assertThat(state.current!!.lastSmsId).isEqualTo(CHECKPOINT)
            assertThat(state.saved.map { it.lastSmsId }.all { it >= CHECKPOINT }).isTrue()
        }

    /** The label store is asked about ages only when the read reached under the checkpoint: the common read is free. */
    @Test
    fun `a read wholly above the checkpoint asks the label store nothing`() =
        runTest {
            state.current = completed()
            messages.pageable += listOf(transactional(CHECKPOINT + 1), transactional(CHECKPOINT + 2))

            scan().catchUp()

            assertThat(labels.classifiedAtCalls).isEqualTo(0)
            assertThat(labels.saved.map { it.message.id }).containsExactly(CHECKPOINT + 1, CHECKPOINT + 2)
        }

    @Test
    fun `a sent message below the checkpoint is not given a label`() =
        runTest {
            state.current = completed()
            messages.pageable += transactional(CHECKPOINT).copy(box = MessageBox.SENT)

            scan().catchUp()

            assertThat(labels.saved).isEmpty()
        }

    /** One tick older than its message is old enough: the boundary is at the message's own date, not near it. */
    @Test
    fun `a label one millisecond older than its message is replaced`() =
        runTest {
            state.current = completed()
            labels.save(staleLabel(CHECKPOINT, classifiedAt = ARRIVED_AT - 1), messageDate = 1)
            messages.pageable += transactional(CHECKPOINT, arrivedAt = ARRIVED_AT)

            scan().catchUp()

            assertThat(labels.saved.single { it.message.id == CHECKPOINT }.classifiedAt).isEqualTo(NOW)
        }

    /** The bound is the precondition, so it is tested on both sides: the id at its edge and the one past it. */
    @Test
    fun `an id inside the window is seen and one just past it is not`() =
        runTest {
            state.current = completed()
            // Window 3 under checkpoint 10 reads ids above 7: 8, 9 and 10. Id 7 is the first one outside.
            messages.pageable += listOf(transactional(7), transactional(8))

            scan(window = 3).catchUp()

            assertThat(labels.saved.map { it.message.id }).containsExactly(8L)
        }

    @Test
    fun `a reused id in the MMS table is caught as well`() =
        runTest {
            state.current = completed().copy(lastMmsId = 4)
            messages.pageable += transactional(4).copy(kind = MessageKind.MMS)

            scan().catchUp()

            assertThat(labels.saved.map { it.message }).containsExactly(MessageRef(4, MessageKind.MMS))
        }

    /**
     * A message above the checkpoint is labelled whatever its label's age: the receiver may have labelled it already.
     * The page **mixes** a message under the checkpoint with it, because a page wholly above is never age-checked
     * at all.
     */
    @Test
    fun `a message above the checkpoint is relabelled even when its label is current`() =
        runTest {
            state.current = completed()
            labels.save(staleLabel(CHECKPOINT, classifiedAt = ARRIVED_AT), messageDate = 1)
            labels.save(staleLabel(CHECKPOINT + 1, classifiedAt = NOW + 1), messageDate = 1)
            messages.pageable += listOf(transactional(CHECKPOINT), transactional(CHECKPOINT + 1))

            scan().catchUp()

            val above = labels.saved.single { it.message.id == CHECKPOINT + 1 }
            assertThat(above.classification.category).isEqualTo(Category.TRANSACTIONAL)
        }

    @Test
    fun `a label read that fails ends the catch-up with the checkpoint where it was`() =
        runTest {
            state.current = completed()
            messages.pageable += listOf(transactional(CHECKPOINT), transactional(CHECKPOINT + 1))
            labels.readFailure = IllegalStateException("database is locked")

            val thrown = runCatching { scan().catchUp() }

            assertThat(thrown.exceptionOrNull()).hasMessageThat().isEqualTo("database is locked")
            assertThat(state.saved).isEmpty()
            assertThat(labels.saved).isEmpty()
        }

    private fun completed() =
        ScanState(
            lastSmsId = CHECKPOINT,
            lastMmsId = 0,
            classifierVersion = CLASSIFIER_VERSION,
            completedAt = COMPLETED_AT,
        )

    private fun staleLabel(
        id: Long,
        classifiedAt: Long,
    ) = MessageLabel(
        message = MessageRef(id, MessageKind.SMS),
        threadId = 1,
        sender = SenderBlockKey(SenderBlockKind.BRAND, "HDFCBK"),
        classification = Classification(Category.PERSONAL, Reason.DEFAULT, 0f),
        classifierVersion = CLASSIFIER_VERSION,
        classifiedAt = classifiedAt,
    )

    private fun transactional(
        id: Long,
        arrivedAt: Long = ARRIVED_AT,
    ) = Message(
        id = id,
        threadId = 1,
        address = "AX-HDFCBK-T",
        body = "Rs 500 debited from a/c XX1234",
        timestamp = arrivedAt,
        box = MessageBox.INBOX,
        isRead = true,
        kind = MessageKind.SMS,
    )

    private companion object {
        const val CHECKPOINT = 10L
        const val PREDECESSOR_LABELLED_AT = 1_000L
        const val COMPLETED_AT = 2_000L
        const val ARRIVED_AT = 3_000L
        const val NOW = 4_000L
    }
}
