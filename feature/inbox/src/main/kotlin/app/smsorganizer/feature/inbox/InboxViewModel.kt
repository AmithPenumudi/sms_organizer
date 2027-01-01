package app.smsorganizer.feature.inbox

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.smsorganizer.core.domain.ArchiveConversation
import app.smsorganizer.core.domain.DeleteConversation
import app.smsorganizer.core.domain.DeleteWindow
import app.smsorganizer.core.domain.MarkAllRead
import app.smsorganizer.core.domain.MarkConversationRead
import app.smsorganizer.core.domain.MarkConversationUnread
import app.smsorganizer.core.domain.MoveConversation
import app.smsorganizer.core.domain.MuteConversation
import app.smsorganizer.core.domain.ObserveInbox
import app.smsorganizer.core.domain.PinConversation
import app.smsorganizer.core.domain.ScanProgressSource
import app.smsorganizer.core.model.Category
import app.smsorganizer.core.model.ConversationSummary
import app.smsorganizer.core.model.SenderBlockKey
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

// One public function per thing the user can do on this screen; the move logic is in MoveOffer.
// `LongParameterList`: the parameters are the use cases the screen's actions call, one each, and a
// holder around them would only move the list (the wiring is manual, ADR-0003).
@Suppress("TooManyFunctions", "LongParameterList")
class InboxViewModel(
    observeInbox: ObserveInbox,
    private val deleteConversation: DeleteConversation,
    private val deleteWindow: DeleteWindow,
    private val markConversationRead: MarkConversationRead,
    private val markConversationUnread: MarkConversationUnread,
    private val markAllRead: MarkAllRead,
    moveConversation: MoveConversation,
    private val pinConversation: PinConversation,
    private val muteConversation: MuteConversation,
    archiveConversation: ArchiveConversation,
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

    private var window: Job? = null

    private val moveOffer = MoveOffer(viewModelScope, moveConversation)

    private val archiveOffer = ArchiveOffer(viewModelScope, archiveConversation)

    val uiState: StateFlow<InboxUiState> =
        combine(
            conversations,
            pending,
            selected,
            // `combine` has typed overloads up to five flows: the two that change
            // what the screen *shows* rather than what it holds go in as one.
            combine(tab, moveOffer.notice, archiveOffer.notice, ::Triple),
            scanProgress.observe(),
        ) { rows, hidden, chosen, (tabNow, move, archived), scan ->
            stateFrom(rows, hidden, chosen, InboxView(tabNow, scan, move, archived))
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

    /** FR-S5: moves the selection's senders to [to], and offers an undo (`MoveOffer`). */
    fun onMoveSelected(to: Category) {
        val rows = conversations.value.orEmpty().filter { it.threadId in selected.value }
        selected.value = emptySet()
        moveOffer.move(rows, to)
    }

    fun onUndoMove() = moveOffer.undo()

    /** FR-M16: pins the selection, or unpins it when every selected conversation is pinned already. */
    fun onPinSelected() {
        val threadIds = selected.value.toList()
        val unpin = uiState.value.selectionPinned
        selected.value = emptySet()
        viewModelScope.launch { guarded { pinConversation(threadIds, pinned = !unpin) } }
    }

    /** FR-M19: mutes the selection, or unmutes it when every selected conversation is muted already. */
    fun onMuteSelected() {
        val threadIds = selected.value.toList()
        val unmute = uiState.value.selectionMuted
        selected.value = emptySet()
        viewModelScope.launch { guarded { muteConversation(threadIds, muted = !unmute) } }
    }

    /** FR-M15: archives the selection, and offers to take it back (`ArchiveOffer`). */
    fun onArchiveSelected() {
        val threadIds = selected.value.toList()
        selected.value = emptySet()
        archiveOffer.archive(threadIds)
    }

    /** TC-ARCH-03: the swipe on one row. */
    fun onArchiveRow(threadId: Long) = archiveOffer.archive(listOf(threadId))

    fun onUndoArchive() = archiveOffer.undo()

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
        // Who each conversation is with, read now: after the delete there is no row to ask, and the delete takes that
        // person's scheduled messages with it (step 2.18). Null for a group, which has no single recipient.
        val senders = rows.filter { it.threadId in baselines }.associate { it.threadId to it.sender }
        selected.value = emptySet()
        startDelete(baselines, senders)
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

    /**
     * TC-READ-16 (step 2.35): the selected conversations go back to unread, each by its newest received message.
     * No notification is touched -- a thread the user marked unread themselves is not one to announce again.
     */
    fun onMarkSelectedUnread() {
        val selection = selected.value
        selected.value = emptySet()
        viewModelScope.launch {
            selection.forEach { threadId -> guarded { markConversationUnread(threadId) } }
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
    private fun startDelete(
        baselines: Map<Long, Long>,
        senders: Map<Long, SenderBlockKey?>,
    ) {
        // Not tidiness: without this an empty delete would `cancel()` the
        // window below and clear `pending`, so a delete still waiting out its
        // undo would quietly never happen.
        if (baselines.isEmpty()) return
        val superseded = pending.value
        window?.cancel()
        pending.value = baselines.keys
        // Held for the whole window: a scheduled message to one of these people that comes due now is neither sent
        // nor cancelled, and is decided when the delete is (step 2.18). Released in `finally`, so an undo (which
        // cancels this coroutine) releases it too -- and only after the delete has taken that person's scheduled
        // messages with it.
        val held = baselines.keys.mapNotNull { senders[it] }
        deleteWindow.hold(held)
        window =
            viewModelScope.launch {
                try {
                    // A second gesture while a window is open commits the first:
                    // the user has moved on, and two open windows would need two
                    // undo bars (step 1.6c).
                    superseded.forEach { threadId -> guarded { deleteConversation(threadId, senders[threadId]) } }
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
                    (baselines.keys - spared).forEach { threadId ->
                        guarded { deleteConversation(threadId, senders[threadId]) }
                    }
                    pending.value = pending.value - baselines.keys
                } finally {
                    deleteWindow.release(held)
                }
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

    private companion object {
        const val TAG = "SmsOrg/Ui"

        const val SUBSCRIPTION_GRACE_MS = 5_000L

        const val UNDO_WINDOW_MS = 10_000L
    }
}
