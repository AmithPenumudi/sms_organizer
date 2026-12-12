package app.smsorganizer.core.domain

import app.smsorganizer.core.model.Category
import app.smsorganizer.core.model.ConversationSummary
import app.smsorganizer.core.model.SenderMove

/**
 * "Move to..." on one or more conversations (FR-S5, `02-architecture.md` §4.4,
 * TC-UC-07): the sender is moved, not the thread -- every message the sender has
 * sent, and every one it sends from now on, whatever operator prefix it arrives
 * under (TC-MOVE-02).
 *
 * What it decides, on top of [LabelRepository.moveSender]:
 * - **A group is not moved.** It is always Personal (`docs/05` §7), so there is
 *   no sender to move and nothing a move could change.
 * - **A conversation already in the tab is not moved**: a move to where it
 *   already is would still rewrite its labels as the user's verdict.
 * - **One sender is moved once**, however many of its threads were selected.
 *
 * @param now epoch milliseconds, a function so a test can hand it a fixed one.
 */
class MoveConversation(
    private val labels: LabelRepository,
    private val now: () -> Long,
) {
    /** The moves that were made, in order, which is what [undo] takes back. Empty if nothing could move. */
    suspend operator fun invoke(
        conversations: List<ConversationSummary>,
        to: Category,
    ): List<SenderMove> =
        conversations
            .filter { it.category != to }
            .mapNotNull { it.sender }
            .distinct()
            .map { sender -> labels.moveSender(sender, to, now()) }

    /** Puts every move back, **last first**: a sender moved twice must end where it began. */
    suspend fun undo(moves: List<SenderMove>) {
        moves.asReversed().forEach { labels.undoMove(it, now()) }
    }
}
