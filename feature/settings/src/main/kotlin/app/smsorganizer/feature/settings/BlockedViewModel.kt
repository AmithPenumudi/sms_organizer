package app.smsorganizer.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.smsorganizer.core.domain.ObserveBlocked
import app.smsorganizer.core.domain.UnblockSenders
import app.smsorganizer.core.model.SenderBlockKey
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * Holds the Blocked folder's state (docs/03 §2). It knows nothing about the
 * provider or about who a sender is: [ObserveBlocked] hands it rows that are
 * already named and already carry their keys.
 *
 * `WhileSubscribed` with the five-second grace period docs/03 §3.3 specifies,
 * as the inbox has: it is what unregisters the provider's `ContentObserver`
 * when the screen goes away, and the grace period is what stops a rotation from
 * tearing the query down and running it again.
 */
class BlockedViewModel(
    observeBlocked: ObserveBlocked,
    private val unblockSenders: UnblockSenders,
) : ViewModel() {
    val uiState: StateFlow<BlockedUiState> =
        observeBlocked()
            .map { conversations -> BlockedUiState(conversations = conversations, isLoading = false) }
            .stateIn(
                scope = viewModelScope,
                started = SharingStarted.WhileSubscribed(SUBSCRIPTION_GRACE_MS),
                initialValue = BlockedUiState(),
            )

    /**
     * Unblocks [senders], which empties the row out of this list and back into
     * the inbox.
     *
     * Nothing is held here about which row that was: both lists are windows onto
     * the same blocked set (`ObserveBlocked`), so the row leaving is the store
     * answering rather than this class remembering.
     */
    fun onUnblock(senders: List<SenderBlockKey>) {
        viewModelScope.launch { unblockSenders(senders) }
    }

    private companion object {
        const val SUBSCRIPTION_GRACE_MS = 5_000L
    }
}
