package app.smsorganizer.core.domain

import app.smsorganizer.core.classifier.SenderParser
import app.smsorganizer.core.model.Category
import app.smsorganizer.core.model.ConversationSummary
import app.smsorganizer.core.testing.FakeLabelRepository
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

/** TC-UC-07's use-case half: what a move decides before it asks the store (docs/07 §3.11). */
class MoveConversationTest {
    private val labels = FakeLabelRepository()
    private val move = MoveConversation(labels) { NOW }
    private val hdfc = SenderParser.blockKey("AX-HDFCBK-T")
    private val icici = SenderParser.blockKey("AX-ICICIB-T")

    @Test
    fun `a conversation's sender is moved to the chosen tab`() =
        runTest {
            val moves = move(listOf(row(1, hdfc, Category.TRANSACTIONAL)), Category.PROMOTIONAL)

            assertThat(labels.moves).containsExactly(hdfc to Category.PROMOTIONAL)
            assertThat(moves.map { it.sender }).containsExactly(hdfc)
        }

    @Test
    fun `a sender with several threads selected is moved once`() =
        runTest {
            move(
                listOf(row(1, hdfc, Category.TRANSACTIONAL), row(2, hdfc, Category.TRANSACTIONAL)),
                Category.PROMOTIONAL,
            )

            assertThat(labels.moves).hasSize(1)
        }

    @Test
    fun `two senders are two moves`() =
        runTest {
            move(
                listOf(row(1, hdfc, Category.TRANSACTIONAL), row(2, icici, Category.TRANSACTIONAL)),
                Category.PROMOTIONAL,
            )

            assertThat(labels.moves.map { it.first }).containsExactly(hdfc, icici)
        }

    /** A group is always Personal (docs/05 §7): no sender, so nothing to move. */
    @Test
    fun `a group is not moved`() =
        runTest {
            val moves = move(listOf(row(1, sender = null, Category.PERSONAL)), Category.PROMOTIONAL)

            assertThat(moves).isEmpty()
            assertThat(labels.moves).isEmpty()
        }

    @Test
    fun `a conversation already in the tab is not moved there`() =
        runTest {
            val moves = move(listOf(row(1, hdfc, Category.PROMOTIONAL)), Category.PROMOTIONAL)

            assertThat(moves).isEmpty()
            assertThat(labels.moves).isEmpty()
        }

    @Test
    fun `the movable ones are moved when the selection also holds a group and one already there`() =
        runTest {
            val moves =
                move(
                    listOf(
                        row(1, null, Category.PERSONAL),
                        row(2, hdfc, Category.PROMOTIONAL),
                        row(3, icici, Category.TRANSACTIONAL),
                    ),
                    Category.PROMOTIONAL,
                )

            assertThat(moves.map { it.sender }).containsExactly(icici)
        }

    @Test
    fun `undo takes the moves back, last first`() =
        runTest {
            val moves =
                move(
                    listOf(row(1, hdfc, Category.TRANSACTIONAL), row(2, icici, Category.TRANSACTIONAL)),
                    Category.PROMOTIONAL,
                )

            move.undo(moves)

            assertThat(labels.undone.map { it.sender }).containsExactly(icici, hdfc).inOrder()
        }

    private fun row(
        id: Long,
        sender: app.smsorganizer.core.model.SenderBlockKey?,
        category: Category,
    ) = ConversationSummary(
        threadId = id,
        displayName = "x",
        snippet = "s",
        timestamp = id,
        isRead = true,
        category = category,
        sender = sender,
    )

    private companion object {
        const val NOW = 1_700_000_005_000L
    }
}
