package app.smsorganizer.feature.inbox

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.smsorganizer.core.domain.ObserveInbox
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

/**
 * Holds the inbox's state (docs/03 §2). It knows nothing about the provider:
 * [ObserveInbox] hands it rows that are already named.
 *
 * `WhileSubscribed` with the five-second grace period docs/03 §3.3 specifies.
 * It is what unregisters the `ContentObserver` when the screen goes away, and
 * the grace period is what stops a rotation from tearing the query down and
 * running it again.
 */
class InboxViewModel(
    observeInbox: ObserveInbox,
) : ViewModel() {
    val uiState: StateFlow<InboxUiState> =
        observeInbox()
            .map { conversations -> InboxUiState(conversations = conversations, isLoading = false) }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(SUBSCRIPTION_GRACE_MS),
                initialValue = InboxUiState(),
            )

    private companion object {
        const val SUBSCRIPTION_GRACE_MS = 5_000L
    }
}
