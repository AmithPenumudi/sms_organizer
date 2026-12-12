package app.smsorganizer.feature.inbox

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.smsorganizer.core.domain.DeleteConversation
import app.smsorganizer.core.domain.MarkAllRead
import app.smsorganizer.core.domain.MarkConversationRead
import app.smsorganizer.core.domain.MoveConversation
import app.smsorganizer.core.domain.ObserveInbox
import app.smsorganizer.core.domain.ScanProgressSource
import app.smsorganizer.core.model.Category
import app.smsorganizer.core.model.ConversationSummary
import app.smsorganizer.core.model.SenderMove
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

class InboxViewModel(
    observeInbox: ObserveInbox,
    private val deleteConversation: DeleteConversation,
    private val markConversationRead: MarkConversationRead,
    private val markAllRead: MarkAllRead,
    private val moveConversation: MoveConversation,
    scanProgress: ScanProgressSource,
) : ViewModel() {
    private val conversations: StateFlow<List<ConversationSummary>?> =
        observeInbox().stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(SUBSCRIPTION_GRACE_MS),
            initialValue = null,
        )

    /**
     * The threads whose delete is waiting out the undo window.
     *
     * A set and not a thread id since step 1.7d: one gesture can be about three
     * conversations, and the requirement is that **one** undo brings all three
     * back (TC-SEL-01).
     */
    private val pending = MutableStateFlow<Set<Long>>(emptySet())

    private val selected = MutableStateFlow<Set<Long>>(emptySet())

    /** The tab on screen. Personal first: it is where an unlabelled conversation is (docs/05 §7). */
    private val tab = MutableStateFlow(Category.PERSONAL)

    /**
     * The move whose undo is on offer. The move is **already made** -- it is not
     * deferred the way a delete is, because nothing about a category is
     * irreversible -- so this holds what each part of it was, for the undo.
     */
    private val moved = MutableStateFlow<Pair<MovedNotice, List<SenderMove>>?>(null)

    private var moveWindow: Job? = null

    private var window: Job? = null

    val uiState: StateFlow<InboxUiState> =
        combine(
            conversations,
            pending,
            selected,
            // `combine` has typed overloads up to five flows: the two that change
            // what the screen *shows* rather than what it holds go in as one.
            combine(tab, moved, ::Pair),
            scanProgress.observe(),
        ) { rows, hidden, chosen, (tabNow, move), scan ->
            stateFrom(rows, hidden, chosen, tabNow, scan, move?.first)
        }.stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(SUBSCRIPTION_GRACE_MS),
            initialValue = stateFrom(rows = null, hidden = emptySet(), chosen = emptySet()),
        )

    /** FR-S2. A selection is of the rows of one tab, so changing tab ends it. */
    fun onSelectTab(category: Category) {
        selected.value = emptySet()
        tab.value = category
    }

    /**
     * FR-S5: moves the senders of the selected conversations to [to], at once, and
     * offers an undo for [UNDO_WINDOW_MS]. A group is skipped and so is a
     * conversation already there (`MoveConversation`); if that leaves nothing, no
     * offer is made.
     *
     * A second move while an offer is up **replaces** it: the first stays made, but
     * its undo is gone, which is the rule a delete's window has too (step 1.6c).
     */
    fun onMoveSelected(to: Category) {
        val rows = conversations.value.orEmpty().filter { it.threadId in selected.value }
        selected.value = emptySet()
        moveWindow?.cancel()
        moveWindow =
            viewModelScope.launch {
                val moves = guardedResult { moveConversation(rows, to) }.orEmpty()
                if (moves.isEmpty()) {
                    moved.value = null
                    return@launch
                }
                moved.value = MovedNotice(to) to moves
                withTimeoutOrNull(UNDO_WINDOW_MS) { awaitCancellation() }
                moved.value = null
            }
    }

    /** Takes the offered move back: the override, the labels and the cached categories. */
    fun onUndoMove() {
        val offered = moved.value ?: return
        moveWindow?.cancel()
        moveWindow = null
        moved.value = null
        viewModelScope.launch { guarded { moveConversation.undo(offered.second) } }
    }

    fun onToggleSelection(threadId: Long) {
        selected.value =
            if (threadId in selected.value) selected.value - threadId else selected.value + threadId
    }

    /** TC-SEL-04: back out of selection mode, not out of the screen. */
    fun onClearSelection() {
        selected.value = emptySet()
    }

    fun onDeleteSelected() {
        val rows = conversations.value.orEmpty()
        val baselines =
            selected.value.associateWith { threadId ->
                // A thread no longer on screen has no baseline to compare an
                // arrival against, so nothing can spare it: the user asked for
                // it to go and it goes.
                rows.firstOrNull { it.threadId == threadId }?.timestamp ?: Long.MAX_VALUE
            }
        selected.value = emptySet()
        startDelete(baselines)
    }

    fun onUndoDelete() {
        window?.cancel()
        window = null
        pending.value = emptySet()
    }

    fun onMarkSelectedRead() {
        val selection = selected.value
        // No empty guard, unlike [startDelete], which has a window to protect:
        // an empty selection here is an empty loop below and nothing else, so a
        // guard would be a branch no test can reach.
        selected.value = emptySet()
        viewModelScope.launch {
            // Thread by thread, because each carries a notification of its own
            // and MarkConversationRead is what takes one down. The provider
            // write it makes is already "every unread row of this thread".
            selection.forEach { threadId -> guarded { markConversationRead(threadId) } }
        }
    }

    /** TC-SEL-03, as far as phase 1 can go -- see [MarkAllRead]. */
    fun onMarkEverythingRead() {
        selected.value = emptySet()
        viewModelScope.launch { guarded { markAllRead() } }
    }

    /**
     * Hides [baselines]' threads, then deletes the ones still hidden when the
     * window runs out.
     *
     * A message arriving in one of them spares **that one and not the rest**,
     * and spares it at once rather than at the end of the window: the row has
     * to come back while the undo bar is still up, or the user is looking at an
     * inbox that disagrees with itself. Handing back the whole selection
     * instead would be a delete that silently did not happen, after the user
     * watched three rows disappear.
     */
    private fun startDelete(baselines: Map<Long, Long>) {
        // Not tidiness: without this an empty delete would `cancel()` the
        // window below and clear `pending`, so a delete still waiting out its
        // undo would quietly never happen.
        if (baselines.isEmpty()) return
        val superseded = pending.value
        window?.cancel()
        pending.value = baselines.keys
        window =
            viewModelScope.launch {
                // A second gesture while a window is open commits the first:
                // the user has moved on, and two open windows would need two
                // undo bars (step 1.6c).
                superseded.forEach { threadId -> guarded { deleteConversation(threadId) } }
                val spared = mutableSetOf<Long>()
                withTimeoutOrNull(UNDO_WINDOW_MS) {
                    conversations.filterNotNull().collect { rows ->
                        baselines.forEach { (threadId, since) ->
                            if (threadId !in spared && rows.hasNewerMessage(threadId, since)) {
                                spared += threadId
                                pending.value = pending.value - threadId
                            }
                        }
                    }
                }
                (baselines.keys - spared).forEach { threadId -> guarded { deleteConversation(threadId) } }
                pending.value = pending.value - baselines.keys
            }
    }

    /**
     * Runs a provider write that is allowed to fail.
     *
     * Every one of these is the last step of a gesture the user has already
     * seen happen, so there is nothing left to tell them and nowhere to put it.
     * `CancellationException` is rethrown, because a cancelled window is not a
     * failed delete.
     */
    @Suppress("TooGenericExceptionCaught")
    private suspend fun guarded(write: suspend () -> Unit) {
        try {
            write()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            Log.w(TAG, "provider write failed", failure)
        }
    }

    /** [guarded], for a write that answers: null when it failed. */
    @Suppress("TooGenericExceptionCaught")
    private suspend fun <T> guardedResult(write: suspend () -> T): T? =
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

        const val SUBSCRIPTION_GRACE_MS = 5_000L

        const val UNDO_WINDOW_MS = 10_000L
    }
}
