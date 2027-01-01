package app.smsorganizer.feature.conversation

import android.util.Log
import app.smsorganizer.core.domain.DeleteMessages
import app.smsorganizer.core.domain.MarkRead
import app.smsorganizer.core.domain.MarkUnread
import app.smsorganizer.core.model.MessageRef
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/**
 * Which messages are selected inside one thread, and what happens to them
 * (step 1.7d, FR-M18, **TC-SEL-02**).
 *
 * A class of its own rather than five more methods on [ConversationViewModel],
 * which is a decision detekt's eleven-function limit forced and which was right
 * anyway: this is a self-contained piece of state with a timer in it, and the
 * ViewModel's other job -- a thread, a draft and a SIM -- shares nothing with
 * it. The inbox's equivalent is inside `InboxViewModel` only because it was
 * written first; if a third selection ever appears, this is the shape to copy.
 *
 * **The undo is a delay in front of the delete, never a restore** (ADR-0009):
 * by the time [deleteSelected]'s window has run out the decision is final, and
 * nothing here tries to put a message back. It is simpler than the inbox's
 * version in one way -- there is no "a message arrived" rule, because nothing
 * arrives *into* a message the way it arrives into a thread.
 */
internal class MessageSelection(
    private val deleteMessages: DeleteMessages,
    private val markRead: MarkRead,
    private val markUnread: MarkUnread,
    private val scope: CoroutineScope,
) {
    /**
     * @param chosen what the user has picked.
     * @param hidden what is off the screen waiting out an undo window. The two
     *   are separate because a delete empties the first and fills the second,
     *   and the bar that answers each is a different bar.
     */
    data class State(
        val chosen: Set<MessageRef> = emptySet(),
        val hidden: Set<MessageRef> = emptySet(),
    )

    private val mutable = MutableStateFlow(State())

    val state: StateFlow<State> = mutable

    private var window: Job? = null

    fun toggle(ref: MessageRef) {
        val chosen = mutable.value.chosen
        mutable.value =
            mutable.value.copy(chosen = if (ref in chosen) chosen - ref else chosen + ref)
    }

    /** TC-SEL-04: back leaves the selection, not the thread. */
    fun clear() {
        mutable.value = mutable.value.copy(chosen = emptySet())
    }

    /**
     * TC-SEL-02.
     *
     * The thread's notification is left alone on purpose: it is about the
     * thread and this is about some of the messages in it, so cancelling would
     * clear the badge for the ones still unread (`MarkRead`).
     */
    fun markSelectedRead() {
        val chosen = mutable.value.chosen.toList()
        // No empty guard, deliberately, and the asymmetry with [deleteSelected]
        // is the point: an empty list here reaches [MarkRead], which drops it
        // (`MarkReadTest`), and nothing else happens. [deleteSelected] *does*
        // guard, because an empty delete there would cancel a window that is
        // already open. A guard here would be a branch no test can reach.
        mutable.value = mutable.value.copy(chosen = emptySet())
        scope.launch { guarded { markRead(chosen) } }
    }

    /**
     * TC-READ-16 (step 2.35): the chosen messages go back to unread; the shade is left alone, as for
     * [markSelectedRead].
     */
    fun markSelectedUnread() {
        val chosen = mutable.value.chosen.toList()
        mutable.value = mutable.value.copy(chosen = emptySet())
        scope.launch { guarded { markUnread(chosen) } }
    }

    fun deleteSelected() {
        val chosen = mutable.value.chosen
        // Not tidiness: without this an empty delete would `cancel()` the
        // window below and wipe `hidden`, so a delete still waiting out its
        // undo would quietly never happen.
        if (chosen.isEmpty()) return
        val superseded = mutable.value.hidden
        window?.cancel()
        mutable.value = State(chosen = emptySet(), hidden = chosen)
        window =
            scope.launch {
                // A second delete while a window is open commits the first: the
                // user has moved on, and two open windows would need two undo
                // bars (step 1.6c).
                if (superseded.isNotEmpty()) guarded { deleteMessages(superseded.toList()) }
                delay(UNDO_WINDOW_MS)
                guarded { deleteMessages(chosen.toList()) }
                mutable.value = mutable.value.copy(hidden = mutable.value.hidden - chosen)
            }
    }

    fun undoDelete() {
        window?.cancel()
        window = null
        mutable.value = mutable.value.copy(hidden = emptySet())
    }

    @Suppress("TooGenericExceptionCaught")
    private suspend fun guarded(write: suspend () -> Unit) {
        try {
            write()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            // The gesture is already over and the rows are already gone from
            // the screen; there is nothing left to tell the user and nowhere
            // to put it. The next read of the provider is the correction.
            Log.w(TAG, "bulk message write failed", failure)
        }
    }

    private companion object {
        const val TAG = "SmsOrg/Ui"

        /** The inbox's window, because it is the same promise (step 1.6c). */
        const val UNDO_WINDOW_MS = 10_000L
    }
}
