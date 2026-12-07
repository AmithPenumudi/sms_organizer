package app.smsorganizer.feature.inbox

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.smsorganizer.core.domain.DeleteConversation
import app.smsorganizer.core.domain.ObserveInbox
import app.smsorganizer.core.model.ConversationSummary
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Holds the inbox's state (docs/03 §2). It knows nothing about the provider:
 * [ObserveInbox] hands it rows that are already named.
 *
 * `WhileSubscribed` with the five-second grace period docs/03 §3.3 specifies.
 * It is what unregisters the `ContentObserver` when the screen goes away, and
 * the grace period is what stops a rotation from tearing the query down and
 * running it again.
 *
 * Since step 1.6c it also holds the **undo window of a delete** (ADR-0009).
 * Nothing is deleted while it is open: the conversation is hidden from the list
 * and the provider is untouched, so undo costs nothing and there is no window in
 * which the user's messages exist only in this app's memory. What that buys is
 * paid for in one place, stated plainly here because it is the whole of the
 * deal: if this ViewModel dies while a window is open -- the process is killed,
 * the Activity is destroyed -- the delete does not happen and the conversation
 * comes back. That is the one direction it is safe to fail in, and the
 * alternative needs somewhere durable to record an intent, which this app has no
 * store for until step 2.1.
 */
class InboxViewModel(
    observeInbox: ObserveInbox,
    private val deleteConversation: DeleteConversation,
) : ViewModel() {
    /**
     * The provider's answer, shared, because two things read it: the screen, and
     * the open undo window watching for a message arriving in the thread it is
     * about to delete. Collecting [ObserveInbox] twice would register a second
     * `ContentObserver` and run every query twice.
     *
     * Null is "the first read has not come back", which is not the same as an
     * empty inbox (see [InboxUiState.isLoading]).
     */
    private val conversations: StateFlow<List<ConversationSummary>?> =
        observeInbox().stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(SUBSCRIPTION_GRACE_MS),
            initialValue = null,
        )

    /**
     * The thread whose delete is waiting, or null when none is.
     *
     * A thread id and nothing else. It held the thread's timestamp too until the
     * mutation run pointed out that nothing ever read it back: what an arrival
     * is recognised against is the value the window's own job closed over, which
     * is the one the user was looking at. A second copy of it in here was a field
     * that could disagree with the comparison it was named after.
     */
    private val pending = MutableStateFlow<Long?>(null)

    /** The open undo window, so a second delete and an undo can both end it. */
    private var window: Job? = null

    val uiState: StateFlow<InboxUiState> =
        combine(conversations, pending, ::stateFrom)
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(SUBSCRIPTION_GRACE_MS),
                // The same function, for the same pair: nothing read and nothing
                // pending. Written out as `InboxUiState()` it was a second
                // statement of what "still loading" looks like, identical by
                // coincidence -- which is why a mutation that made `stateFrom`
                // never report loading survived the whole suite.
                initialValue = stateFrom(rows = null, hidden = null),
            )

    /**
     * Hides the conversation, offers undo, and deletes it when the window runs
     * out (step 1.6c).
     *
     * A second delete while one is pending commits the first: its undo offer is
     * being taken off the screen, and an offer the user can no longer accept has
     * expired. The commit is the first thing the new window's job does rather
     * than something done before launching it, so there is one place that calls
     * the use case.
     */
    fun onDelete(
        threadId: Long,
        lastMessageAt: Long,
    ) {
        val superseded = pending.value
        window?.cancel()
        pending.value = threadId
        window =
            viewModelScope.launch {
                superseded?.let { commit(it) }
                // Whichever comes first: the window running out, or a message
                // arriving in the thread. `withTimeoutOrNull` answers null for
                // the first and the list that proved it for the second, so the
                // two cannot both be read as the same thing.
                val arrived =
                    withTimeoutOrNull(UNDO_WINDOW_MS) {
                        conversations.filterNotNull().first { rows -> rows.hasNewerMessage(threadId, lastMessageAt) }
                    }
                if (arrived == null) commit(threadId)
                pending.value = null
            }
    }

    /** Keeps the conversation: cancels the window before it can commit. */
    fun onUndoDelete() {
        window?.cancel()
        window = null
        pending.value = null
    }

    /**
     * Deletes the conversation, and survives a provider that refuses.
     *
     * An exception escaping a `viewModelScope` coroutine takes the process down,
     * and the one thing that can throw here is the provider -- losing the SMS
     * role mid-window is enough. What the user gets instead is the conversation
     * back on the next read, which is the truth: it was not deleted. The stage
     * and the exception are logged and nothing else, never an address or a body
     * (CLAUDE.md).
     *
     * Cancellation is rethrown rather than logged as a failure, because it is
     * not one: a window cancelled by an undo or by a second delete is this class
     * ending its own work, and swallowing it here would have the rest of the job
     * run on after the job was told to stop.
     */
    @Suppress("TooGenericExceptionCaught")
    private suspend fun commit(threadId: Long) {
        try {
            deleteConversation(threadId)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            Log.w(TAG, "delete failed", failure)
        }
    }

    /**
     * A message arriving in a thread whose delete is pending **cancels** it,
     * which is the rule archiving gets for the same reason in step 2.5: a delete
     * that swallowed a message the user has never seen is indistinguishable from
     * losing one (NFR-3). The thread comes back with the new message in it and
     * the user can delete it again, having seen what they are deleting.
     *
     * Strictly newer, against what the row said when they asked. Equal is the
     * same message: the inbox re-emits for every change in the provider --
     * another thread being read, a status report landing -- and treating those
     * as arrivals would make a delete depend on whether anything else happened
     * in the ten seconds after it.
     *
     * What is left is the gap between the provider's last notification and the
     * delete statement itself. No API available to this app closes it: there is
     * no transaction across `content://sms` and `content://mms`, let alone one
     * that could span the carrier's own delivery.
     */
    private fun List<ConversationSummary>.hasNewerMessage(
        threadId: Long,
        since: Long,
    ): Boolean = any { it.threadId == threadId && it.timestamp > since }

    private fun stateFrom(
        rows: List<ConversationSummary>?,
        hidden: Long?,
    ) = InboxUiState(
        conversations = rows.orEmpty().filterNot { it.threadId == hidden },
        isLoading = rows == null,
        isDeletePending = hidden != null,
    )

    private companion object {
        const val TAG = "SmsOrg/Ui"

        const val SUBSCRIPTION_GRACE_MS = 5_000L

        /**
         * How long undo stays on offer, and so how long the delete waits.
         *
         * Material's own "long" snackbar duration, because the snackbar and the
         * window are the same thing: the offer disappearing at a different
         * moment from the one it is an offer about is the bug this number being
         * in one place prevents (docs/10 §5).
         */
        const val UNDO_WINDOW_MS = 10_000L
    }
}
