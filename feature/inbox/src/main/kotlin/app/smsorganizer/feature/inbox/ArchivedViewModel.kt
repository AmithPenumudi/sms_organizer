package app.smsorganizer.feature.inbox

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.smsorganizer.core.domain.ArchiveConversation
import app.smsorganizer.core.domain.ObserveArchived
import app.smsorganizer.core.model.ConversationSummary
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn

/** The Archived folder (FR-M15, step 2.5a): what is in it, and the offer after taking one out. */
data class ArchivedUiState(
    val conversations: List<ConversationSummary> = emptyList(),
    val isLoading: Boolean = true,
    /** A conversation just moved back to the inbox, with the offer to put it back; null when none. */
    val unarchived: ArchivedNotice? = null,
) {
    val isEmpty: Boolean get() = !isLoading && conversations.isEmpty()
}

class ArchivedViewModel(
    observeArchived: ObserveArchived,
    archiveConversation: ArchiveConversation,
) : ViewModel() {
    private val offer = ArchiveOffer(viewModelScope, archiveConversation, toArchived = false)

    val uiState: StateFlow<ArchivedUiState> =
        combine(observeArchived(), offer.notice) { rows, notice ->
            ArchivedUiState(conversations = rows, isLoading = false, unarchived = notice)
        }.stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(SUBSCRIPTION_GRACE_MS),
            initialValue = ArchivedUiState(),
        )

    /** The swipe: back to the inbox, with an undo. */
    fun onUnarchive(threadId: Long) = offer.archive(listOf(threadId))

    fun onUndo() = offer.undo()

    private companion object {
        const val SUBSCRIPTION_GRACE_MS = 5_000L
    }
}
