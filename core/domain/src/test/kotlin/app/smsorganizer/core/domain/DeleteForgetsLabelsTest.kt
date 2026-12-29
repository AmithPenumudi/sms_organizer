package app.smsorganizer.core.domain

import app.smsorganizer.core.model.LabelRef
import app.smsorganizer.core.model.Message
import app.smsorganizer.core.model.MessageBox
import app.smsorganizer.core.model.MessageKind
import app.smsorganizer.core.model.MessageRef
import app.smsorganizer.core.testing.FakeConversationMetaRepository
import app.smsorganizer.core.testing.FakeLabelMaintenance
import app.smsorganizer.core.testing.FakeLabelRepository
import app.smsorganizer.core.testing.FakeMessageRepository
import app.smsorganizer.core.testing.FakeNotifier
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

/**
 * The app's own deletes taking their labels with them, once the provider has
 * answered (step 2.2e, ADR-0019): what keeps reconcile's mass-delete refusal out of
 * the way of auto-clean (FR-S8).
 */
class DeleteForgetsLabelsTest {
    private val messages = FakeMessageRepository()
    private val maintenance = FakeLabelMaintenance()
    private val notifier = FakeNotifier()
    private val reported = mutableListOf<String>()
    private val forget =
        ForgetLabels(
            maintenance,
            RefreshConversationCategories(
                messages,
                FakeLabelRepository(),
                maintenance,
            ) { stage, _ -> reported += stage },
        ) { stage, _ -> reported += stage }
    private val deleteConversation =
        DeleteConversation(messages, notifier, forget, FakeConversationMetaRepository(), {}) { stage, _ ->
            reported +=
                stage
        }
    private val deleteMessages = DeleteMessages(messages, forget)

    @Test
    fun `deleting a conversation drops that thread's labels and no other thread's`() =
        runTest {
            label(1, thread = 7)
            label(2, thread = 7)
            label(3, thread = 8)

            deleteConversation(7)

            assertThat(maintenance.labels.map { it.ref.id }).containsExactly(3L)
            assertThat(maintenance.threadsDeleted).containsExactly(7L)
        }

    @Test
    fun `a deleted conversation's cache is emptied`() =
        runTest {
            label(1, thread = 7)

            deleteConversation(7)

            assertThat(maintenance.cache[7]).isEqualTo(null to null)
        }

    /** The labels are derived; the messages are the user's. Nothing is dropped for a delete that did not happen. */
    @Test
    fun `a delete the provider refused leaves the labels`() =
        runTest {
            label(1, thread = 7)
            messages.deleteFailure = IllegalStateException("refused")

            runCatching { deleteConversation(7) }

            assertThat(maintenance.labels).hasSize(1)
            assertThat(maintenance.threadsDeleted).isEmpty()
        }

    @Test
    fun `a label store that fails does not fail the delete, and is reported`() =
        runTest {
            label(1, thread = 7)
            maintenance.deleteFailure = IllegalStateException("database is locked")

            deleteConversation(7)

            assertThat(messages.deletedThreads).containsExactly(7L)
            assertThat(notifier.cancelled).contains(7L)
            assertThat(reported).containsExactly("forgetThread")
        }

    @Test
    fun `deleting messages drops exactly their labels and refreshes their threads`() =
        runTest {
            label(1, thread = 7)
            label(2, thread = 7)
            label(3, thread = 8)

            deleteMessages(listOf(MessageRef(1, MessageKind.SMS), MessageRef(3, MessageKind.SMS)))

            assertThat(maintenance.labels.map { it.ref.id }).containsExactly(2L)
            assertThat(maintenance.cache.keys).containsExactly(7L, 8L)
        }

    @Test
    fun `a message delete the provider refused leaves the labels`() =
        runTest {
            label(1, thread = 7)
            messages.messageWriteFailure = IllegalStateException("refused")

            runCatching { deleteMessages(listOf(MessageRef(1, MessageKind.SMS))) }

            assertThat(maintenance.labels).hasSize(1)
        }

    /** TC-DEL-02: the provider can refuse without throwing; a row that is still there keeps its label. */
    @Test
    fun `a message the provider silently left in place keeps its label`() =
        runTest {
            messages.pageable += message(1, thread = 7, timestamp = 1_000)
            messages.pageable += message(2, thread = 8, timestamp = 2_000)
            messages.undeletable += MessageRef(1, MessageKind.SMS)
            label(1, thread = 7)
            label(2, thread = 8)

            deleteMessages(listOf(MessageRef(1, MessageKind.SMS), MessageRef(2, MessageKind.SMS)))

            assertThat(maintenance.labels.map { it.ref.id }).containsExactly(1L)
        }

    @Test
    fun `a provider that cannot say what is left keeps every label and does not fail the delete`() =
        runTest {
            label(1, thread = 7)
            messages.undeletable += MessageRef(1, MessageKind.SMS)
            messages.existenceFailure = SecurityException("no permission")

            deleteMessages(listOf(MessageRef(1, MessageKind.SMS)))

            assertThat(maintenance.labels).hasSize(1)
            assertThat(reported).containsExactly("forgetMessages")
        }

    /** The count says they all went, so there is nothing to ask. */
    @Test
    fun `a delete that removed everything asked for is not followed by a second question`() =
        runTest {
            messages.pageable += message(1, thread = 7, timestamp = 1_000)
            label(1, thread = 7)

            deleteMessages(listOf(MessageRef(1, MessageKind.SMS)))

            assertThat(messages.existenceQueries).isEmpty()
            assertThat(maintenance.labels).isEmpty()
        }

    @Test
    fun `a label store that fails does not fail a message delete`() =
        runTest {
            label(1, thread = 7)
            maintenance.deleteFailure = IllegalStateException("database is locked")

            deleteMessages(listOf(MessageRef(1, MessageKind.SMS)))

            assertThat(messages.deletedMessages).hasSize(1)
            assertThat(reported).containsExactly("forgetMessages")
        }

    @Test
    fun `an empty selection asks nothing of either store`() =
        runTest {
            label(1, thread = 7)

            deleteMessages(emptyList())

            assertThat(messages.deletedMessages).isEmpty()
            assertThat(maintenance.deleteCalls).isEmpty()
        }

    /** After a delete the thread's newest message is the next one: its label's category and its date. */
    @Test
    fun `deleting the newest message sets the cache from the one before it`() =
        runTest {
            messages.pageable += message(1, thread = 7, timestamp = 1_000)
            messages.pageable += message(2, thread = 7, timestamp = 2_000)
            val labels = FakeLabelRepository()
            labels.save(classified(1, app.smsorganizer.core.model.Category.PROMOTIONAL), messageDate = 1_000)
            val refresh = RefreshConversationCategories(messages, labels, maintenance) { stage, _ -> reported += stage }
            val delete = DeleteMessages(messages, ForgetLabels(maintenance, refresh) { stage, _ -> reported += stage })
            label(1, thread = 7)
            label(2, thread = 7)

            delete(listOf(MessageRef(2, MessageKind.SMS)))

            assertThat(maintenance.cache[7])
                .isEqualTo(app.smsorganizer.core.model.Category.PROMOTIONAL to 1_000L)
        }

    /** A newest message nothing has labelled yet is "no category", not the one before it and not a stale date. */
    @Test
    fun `a newest message with no label empties the cache`() =
        runTest {
            messages.pageable += message(2, thread = 7, timestamp = 2_000)
            label(1, thread = 7)
            label(2, thread = 7)
            maintenance.labels.removeAll { it.ref.id == 2L }

            deleteMessages(listOf(MessageRef(1, MessageKind.SMS)))

            assertThat(maintenance.cache[7]).isEqualTo(null to null)
        }

    private fun label(
        id: Long,
        thread: Long,
    ) {
        maintenance.labels += LabelRef(MessageRef(id, MessageKind.SMS), thread)
    }

    private fun message(
        id: Long,
        thread: Long,
        timestamp: Long,
    ) = Message(
        id = id,
        threadId = thread,
        address = "AX-HDFCBK-T",
        body = "x",
        timestamp = timestamp,
        box = MessageBox.INBOX,
        isRead = true,
    )

    private fun classified(
        id: Long,
        category: app.smsorganizer.core.model.Category,
    ) = app.smsorganizer.core.model.MessageLabel(
        message = MessageRef(id, MessageKind.SMS),
        threadId = 7,
        sender =
            app.smsorganizer.core.classifier.SenderParser
                .blockKey("AX-HDFCBK-T"),
        classification =
            app.smsorganizer.core.model.Classification(
                category,
                app.smsorganizer.core.model.Reason.DLT_SUFFIX,
                0.9f,
            ),
        classifierVersion = 1,
        classifiedAt = 1,
    )
}
