package app.smsorganizer.core.domain

import app.smsorganizer.core.classifier.SenderParser
import app.smsorganizer.core.domain.ReconcileLabels.Outcome
import app.smsorganizer.core.model.Category
import app.smsorganizer.core.model.Classification
import app.smsorganizer.core.model.LabelRef
import app.smsorganizer.core.model.LabelWrite
import app.smsorganizer.core.model.Message
import app.smsorganizer.core.model.MessageBox
import app.smsorganizer.core.model.MessageKind
import app.smsorganizer.core.model.MessageLabel
import app.smsorganizer.core.model.MessageRef
import app.smsorganizer.core.model.Reason
import app.smsorganizer.core.testing.FakeLabelMaintenance
import app.smsorganizer.core.testing.FakeLabelRepository
import app.smsorganizer.core.testing.FakeMessageRepository
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

/**
 * TC-DB-03 and what makes it safe to run (step 2.2e, ADR-0019): orphans go,
 * everything else stays, and a provider that cannot be believed is not believed.
 */
class ReconcileLabelsTest {
    private val messages = FakeMessageRepository()
    private val maintenance = FakeLabelMaintenance()
    private val labels = FakeLabelRepository()
    private val reported = mutableListOf<String>()
    private val reconcile =
        ReconcileLabels(
            messages,
            maintenance,
            RefreshConversationCategories(messages, labels, maintenance) { stage, _ -> reported += stage },
        )

    @Test
    fun `a label whose message is gone is deleted and one whose message is there is kept`() =
        runTest {
            messages.has(1, thread = 7)
            label(1, thread = 7)
            label(2, thread = 7)

            val result = reconcile()

            assertThat(result).isEqualTo(ReconcileLabels.Result(Outcome.DONE, examined = 2, orphans = 1, deleted = 1))
            assertThat(maintenance.labels.map { it.ref.id }).containsExactly(1L)
        }

    /** The two tables count from 1: the same id in the other table is another message. */
    @Test
    fun `a label is looked for in its own table`() =
        runTest {
            messages.has(5, thread = 7, kind = MessageKind.SMS)
            label(5, thread = 7, kind = MessageKind.MMS)
            label(5, thread = 7, kind = MessageKind.SMS)

            reconcile()

            assertThat(maintenance.labels.map { it.ref }).containsExactly(MessageRef(5, MessageKind.SMS))
        }

    @Test
    fun `an empty table is a run that did nothing`() =
        runTest {
            assertThat(reconcile()).isEqualTo(ReconcileLabels.Result(Outcome.DONE, 0, 0, 0))
        }

    @Test
    fun `labels are read a page at a time, and the provider is asked about each page`() =
        runTest {
            for (id in 1L..1_200L) {
                messages.has(id, thread = 7)
                label(id, thread = 7)
            }

            reconcile()

            assertThat(messages.existenceQueries.map { it.second.size }).containsExactly(500, 500, 200).inOrder()
        }

    // ---- the provider that cannot be believed ----

    @Test
    fun `a provider that fails ends the run before anything is deleted`() =
        runTest {
            label(1, thread = 7)
            messages.existenceFailure = SecurityException("not the default SMS app")

            val failure = runCatching { reconcile() }.exceptionOrNull()

            assertThat(failure).isInstanceOf(SecurityException::class.java)
            assertThat(maintenance.labels).hasSize(1)
            assertThat(maintenance.deleteCalls).isEmpty()
        }

    /** The orphans of page one are not deleted just because page two found some: deletion waits for the whole table. */
    @Test
    fun `a provider that dies on the second page deletes nothing from the first`() =
        runTest {
            for (id in 1L..1_000L) label(id, thread = 7)
            messages.existenceFailureFromCall = 2

            val failure = runCatching { reconcile() }.exceptionOrNull()

            assertThat(failure).isInstanceOf(IllegalStateException::class.java)
            assertThat(maintenance.labels).hasSize(1_000)
            assertThat(maintenance.deleteCalls).isEmpty()
        }

    /** The worst case: a provider that answers "none of these exist" to everything. */
    @Test
    fun `a provider that says nothing exists deletes nothing from a table above the floor`() =
        runTest {
            for (id in 1L..1_000L) {
                messages.has(id, thread = 7)
                label(id, thread = 7)
            }
            messages.existenceLies = true

            val result = reconcile()

            assertThat(result.outcome).isEqualTo(Outcome.REFUSED)
            assertThat(result.deleted).isEqualTo(0)
            assertThat(maintenance.labels).hasSize(1_000)
            assertThat(maintenance.deleteCalls).isEmpty()
        }

    // The refusal's two sides, each tested, because a rule with two sides tested from one passes the wrong one.

    @Test
    fun `just over half and just over the floor is refused`() =
        runTest {
            // 101 orphans of 201: more than half, more than 100.
            for (id in 1L..101L) label(id, thread = 7)
            for (id in 102L..201L) {
                messages.has(id, thread = 7)
                label(id, thread = 7)
            }

            assertThat(reconcile().outcome).isEqualTo(Outcome.REFUSED)
            assertThat(maintenance.labels).hasSize(201)
        }

    @Test
    fun `exactly half is not a mass delete`() =
        runTest {
            // 150 orphans of 300: half, not more than half.
            for (id in 1L..150L) label(id, thread = 7)
            for (id in 151L..300L) {
                messages.has(id, thread = 7)
                label(id, thread = 7)
            }

            val result = reconcile()

            assertThat(result.outcome).isEqualTo(Outcome.DONE)
            assertThat(maintenance.labels).hasSize(150)
        }

    @Test
    fun `at the floor a table that lost most of itself is cleaned`() =
        runTest {
            // 100 orphans of 110: more than half but not more than 100.
            for (id in 1L..100L) label(id, thread = 7)
            for (id in 101L..110L) {
                messages.has(id, thread = 7)
                label(id, thread = 7)
            }

            val result = reconcile()

            assertThat(result.outcome).isEqualTo(Outcome.DONE)
            assertThat(maintenance.labels).hasSize(10)
        }

    /** More orphans than one batch: every batch is deleted, not the first. */
    @Test
    fun `more orphans than a batch are all deleted`() =
        runTest {
            for (id in 1L..600L) label(id, thread = 7)
            for (id in 601L..1_300L) {
                messages.has(id, thread = 7)
                label(id, thread = 7)
            }

            val result = reconcile()

            assertThat(result.deleted).isEqualTo(600)
            assertThat(maintenance.labels).hasSize(700)
            assertThat(maintenance.deleteCalls.map { it.size }).containsExactly(500, 100).inOrder()
        }

    @Test
    fun `a table above the floor that lost a minority is cleaned`() =
        runTest {
            for (id in 1L..200L) label(id, thread = 7)
            for (id in 201L..1_000L) {
                messages.has(id, thread = 7)
                label(id, thread = 7)
            }

            assertThat(reconcile().outcome).isEqualTo(Outcome.DONE)
            assertThat(maintenance.labels).hasSize(800)
        }

    // ---- every label an orphan: the shape of a provider that lies ----

    @Test
    fun `when every label is an orphan nothing is deleted, however few there are`() =
        runTest {
            label(1, thread = 7)
            label(2, thread = 7)
            label(3, thread = 8)

            val result = reconcile()

            assertThat(result.outcome).isEqualTo(Outcome.REFUSED)
            assertThat(maintenance.labels).hasSize(3)
            assertThat(maintenance.deleteCalls).isEmpty()
        }

    @Test
    fun `when one label's message exists the others are deleted`() =
        runTest {
            messages.has(3, thread = 8)
            label(1, thread = 7)
            label(2, thread = 7)
            label(3, thread = 8)

            val result = reconcile()

            assertThat(result.outcome).isEqualTo(Outcome.DONE)
            assertThat(maintenance.labels.map { it.ref.id }).containsExactly(3L)
        }

    @Test
    fun `a single label whose message is gone is kept, until some message exists`() =
        runTest {
            label(1, thread = 7)

            assertThat(reconcile().outcome).isEqualTo(Outcome.REFUSED)
            assertThat(maintenance.labels).hasSize(1)
        }

    // ---- the race ----

    /**
     * A message arrives while a run is in progress: the provider row first and the label
     * after it, as the receive path does. The run asks about a label only after
     * reading it, so the provider it asks has the message.
     */
    @Test
    fun `a message that arrives while the run is in progress keeps its label`() =
        runTest {
            messages.has(1, thread = 7)
            label(1, thread = 7)
            messages.onExistenceQuery = {
                if (messages.pageable.none { it.id == 99L }) {
                    messages.has(99, thread = 7)
                    label(99, thread = 7)
                }
            }

            reconcile()

            assertThat(maintenance.labels.map { it.ref.id }).containsExactly(1L, 99L)
        }

    // ---- the cache ----

    @Test
    fun `a thread that lost its newest message takes the new newest one's category and date`() =
        runTest {
            messages.has(1, thread = 7, timestamp = 1_000)
            label(1, thread = 7)
            label(2, thread = 7)
            labels.save(classified(1, Category.TRANSACTIONAL), messageDate = 1_000)

            reconcile()

            assertThat(maintenance.cache[7]).isEqualTo(Category.TRANSACTIONAL to 1_000L)
        }

    @Test
    fun `a thread with nothing left has its cache emptied, not its row deleted`() =
        runTest {
            messages.has(3, thread = 8)
            label(1, thread = 7)
            label(3, thread = 8)

            reconcile()

            assertThat(maintenance.cache[7]).isEqualTo(null to null)
        }

    @Test
    fun `a thread nobody lost a label in is not touched`() =
        runTest {
            messages.has(1, thread = 7)
            messages.has(3, thread = 8)
            label(1, thread = 7)
            label(2, thread = 8)
            label(3, thread = 8)

            reconcile()

            assertThat(maintenance.cache.keys).containsExactly(8L)
        }

    @Test
    fun `a thread the provider cannot answer for is left alone, reported, and the delete still stands`() =
        runTest {
            messages.has(3, thread = 8)
            label(1, thread = 7)
            label(3, thread = 8)
            messages.latestFailure = IllegalStateException("no cursor")

            val result = reconcile()

            assertThat(result.outcome).isEqualTo(Outcome.DONE)
            assertThat(maintenance.labels.map { it.ref.id }).containsExactly(3L)
            assertThat(maintenance.cache).isEmpty()
            assertThat(reported).containsExactly("refreshCategory")
        }

    private fun FakeMessageRepository.has(
        id: Long,
        thread: Long,
        kind: MessageKind = MessageKind.SMS,
        timestamp: Long = 1_000,
    ) {
        pageable +=
            Message(
                id = id,
                threadId = thread,
                address = "AX-HDFCBK-T",
                body = "x",
                timestamp = timestamp,
                box = MessageBox.INBOX,
                isRead = true,
                kind = kind,
            )
    }

    private fun label(
        id: Long,
        thread: Long,
        kind: MessageKind = MessageKind.SMS,
    ) {
        maintenance.labels += LabelRef(MessageRef(id, kind), thread)
    }

    private fun classified(
        id: Long,
        category: Category,
    ) = MessageLabel(
        message = MessageRef(id, MessageKind.SMS),
        threadId = 7,
        sender = SenderParser.blockKey("AX-HDFCBK-T"),
        classification = Classification(category, Reason.DLT_SUFFIX, 0.9f),
        classifierVersion = 1,
        classifiedAt = 1,
    )

    @Suppress("unused")
    private val unusedWrite = LabelWrite::class
}
