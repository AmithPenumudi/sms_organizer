package app.smsorganizer.core.domain

import app.smsorganizer.core.classifier.SenderParser
import app.smsorganizer.core.model.Category
import app.smsorganizer.core.model.CategoryExplanation
import app.smsorganizer.core.model.CategoryExplanation.Basis
import app.smsorganizer.core.model.Classification
import app.smsorganizer.core.model.LabelWrite
import app.smsorganizer.core.model.MessageKind
import app.smsorganizer.core.model.MessageLabel
import app.smsorganizer.core.model.MessageRef
import app.smsorganizer.core.model.Reason
import app.smsorganizer.core.testing.FakeLabelRepository
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test

/** "Why this category?" (step 2.2d): what is read back, and the two answers that have no label (docs/07 §3.11). */
class ExplainCategoryTest {
    private val labels = FakeLabelRepository()
    private val explain = ExplainCategory(labels)
    private val latest = MessageRef(5, MessageKind.SMS)

    @Test
    fun `each reason the classifier records is its own basis`() =
        runTest {
            val expected =
                mapOf(
                    Reason.USER_OVERRIDE to Basis.YOUR_CHOICE,
                    Reason.CONTACT to Basis.CONTACT,
                    Reason.DLT_SUFFIX to Basis.DLT_SUFFIX,
                    Reason.CONTENT to Basis.CONTENT,
                    Reason.ML to Basis.ML,
                    Reason.PHONE_NUMBER to Basis.PHONE_NUMBER,
                    Reason.NUMBER_CONTENT to Basis.NUMBER_CONTENT,
                    Reason.DEFAULT to Basis.DEFAULT,
                )
            assertThat(expected.keys).containsExactlyElementsIn(Reason.entries)

            // One message each: a verdict never displaces the user's, so a
            // shared message would keep answering YOUR_CHOICE.
            for ((index, entry) in expected.entries.withIndex()) {
                val message = MessageRef(100L + index, MessageKind.SMS)
                labels.save(label(message, Category.TRANSACTIONAL, entry.key), messageDate = 1)
                assertThat(explain(message, isGroup = false).basis).isEqualTo(entry.value)
            }
        }

    @Test
    fun `the category is the label's, not Personal`() =
        runTest {
            labels.save(label(latest, Category.PROMOTIONAL, Reason.CONTENT), messageDate = 1)

            assertThat(explain(latest, isGroup = false))
                .isEqualTo(CategoryExplanation(Category.PROMOTIONAL, Basis.CONTENT))
        }

    /** The tab is decided by the newest message, so it is the newest message's label that is read. */
    @Test
    fun `an older message's label is not the answer`() =
        runTest {
            val older = MessageRef(4, MessageKind.SMS)
            labels.save(label(older, Category.PROMOTIONAL, Reason.CONTENT), messageDate = 1)
            labels.save(label(latest, Category.TRANSACTIONAL, Reason.DLT_SUFFIX), messageDate = 2)

            assertThat(explain(latest, isGroup = false))
                .isEqualTo(CategoryExplanation(Category.TRANSACTIONAL, Basis.DLT_SUFFIX))
        }

    @Test
    fun `a message with no label yet is not sorted, and is shown under Personal`() =
        runTest {
            assertThat(explain(latest, isGroup = false))
                .isEqualTo(CategoryExplanation(Category.PERSONAL, Basis.NOT_SORTED_YET))
        }

    /**
     * TC-SCAN-19 (step 2.34). A thread with nothing received in it -- only messages the user sent, or none -- has no
     * label **and never will**: sorting happens when a received message is classified. "Not sorted yet" promises a
     * sorting that cannot happen, so it must not be the answer.
     */
    @Test
    fun `a thread with nothing received is not told it is waiting to be sorted`() =
        runTest {
            assertThat(explain(null, isGroup = false))
                .isEqualTo(CategoryExplanation(Category.PERSONAL, Basis.NOTHING_RECEIVED))
        }

    /** A group is Personal by rule and has no label: the answer must not depend on reading the store. */
    @Test
    fun `a group is always Personal and reads nothing`() =
        runTest {
            labels.save(label(latest, Category.PROMOTIONAL, Reason.CONTENT), messageDate = 1)
            labels.readFailure = IllegalStateException("not opened")

            assertThat(explain(latest, isGroup = true))
                .isEqualTo(CategoryExplanation(Category.PERSONAL, Basis.GROUP))
        }

    /** The group rule comes first (docs/05 §7): a group of only sent messages is a group, not "nothing received". */
    @Test
    fun `a group with nothing received is still a group`() =
        runTest {
            labels.readFailure = IllegalStateException("not opened")

            assertThat(explain(null, isGroup = true))
                .isEqualTo(CategoryExplanation(Category.PERSONAL, Basis.GROUP))
        }

    /** A store that cannot be read is not "not sorted yet": it is an error the caller must see. */
    @Test
    fun `an unreadable store is an error and not not-sorted`() {
        labels.readFailure = IllegalStateException("not opened")

        assertThrows(IllegalStateException::class.java) {
            kotlinx.coroutines.runBlocking { explain(latest, isGroup = false) }
        }
    }

    private fun label(
        message: MessageRef,
        category: Category,
        reason: Reason,
    ) = MessageLabel(
        message = message,
        threadId = 1,
        sender = SenderParser.blockKey("AX-HDFCBK-T"),
        classification = Classification(category, reason, 0.9f),
        classifierVersion = 1,
        classifiedAt = 1,
    )
}
