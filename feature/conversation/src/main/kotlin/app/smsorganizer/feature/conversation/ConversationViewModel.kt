package app.smsorganizer.feature.conversation

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.smsorganizer.core.domain.ObserveConversation
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

/**
 * Holds one conversation's state (docs/03 §2).
 *
 * No events yet: sending is step 1.4, and deleting is 1.6. Until then the only
 * thing the user can do here is leave, which is navigation and belongs to the
 * route.
 */
class ConversationViewModel(
    observeConversation: ObserveConversation,
    threadId: Long,
) : ViewModel() {
    val uiState: StateFlow<ConversationUiState> =
        observeConversation(threadId)
            .map { detail ->
                ConversationUiState(
                    title = detail.displayName,
                    messages = detail.messages,
                    isLoading = false,
                )
            }.stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(SUBSCRIPTION_GRACE_MS),
                initialValue = ConversationUiState(),
            )

    private companion object {
        /** The same five seconds as the inbox (docs/03 §3.3). */
        const val SUBSCRIPTION_GRACE_MS = 5_000L
    }
}
