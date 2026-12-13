package app.smsorganizer.feature.inbox

import android.util.Log
import app.smsorganizer.core.domain.MoveConversation
import app.smsorganizer.core.model.Category
import app.smsorganizer.core.model.ConversationSummary
import app.smsorganizer.core.model.SenderMove
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * "Move to..." and the offer to take it back (FR-S5, step 2.2c): the move is made
 * **at once** -- it is not deferred the way a delete is, because nothing about a
 * category is irreversible -- and this holds what each part of it was, for
 * [undo], for as long as the offer stands.
 *
 * A second move while an offer is up **replaces** it: the first stays made, but its
 * undo is gone, which is the rule a delete's window has too (step 1.6c).
 */
internal class MoveOffer(
    private val scope: CoroutineScope,
    private val moveConversation: MoveConversation,
) {
    private val offered = MutableStateFlow<Pair<MovedNotice, List<SenderMove>>?>(null)
    private var window: Job? = null

    /** What the undo bar says, or null when there is no offer. */
    val notice: Flow<MovedNotice?> = offered.map { it?.first }

    /**
     * Moves the senders of [rows] to [to] and offers an undo for [UNDO_WINDOW_MS].
     * A group is skipped and so is a conversation already there
     * (`MoveConversation`); if that leaves nothing, or the move fails, no offer is
     * made.
     */
    fun move(
        rows: List<ConversationSummary>,
        to: Category,
    ) {
        window?.cancel()
        window =
            scope.launch {
                val moves = attempt { moveConversation(rows, to) }.orEmpty()
                if (moves.isEmpty()) {
                    offered.value = null
                    return@launch
                }
                offered.value = MovedNotice(to) to moves
                withTimeoutOrNull(UNDO_WINDOW_MS) { awaitCancellation() }
                offered.value = null
            }
    }

    /** Takes the offered move back: the override, the labels and the cached categories. */
    fun undo() {
        val moves = offered.value?.second ?: return
        window?.cancel()
        window = null
        offered.value = null
        scope.launch { attempt { moveConversation.undo(moves) } }
    }

    /** A write that may fail: null when it did. Cancellation is not a failure. */
    @Suppress("TooGenericExceptionCaught")
    private suspend fun <T> attempt(write: suspend () -> T): T? =
        try {
            write()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            Log.w(TAG, "move failed", failure)
            null
        }

    private companion object {
        const val TAG = "SmsOrg/Ui"
        const val UNDO_WINDOW_MS = 10_000L
    }
}
