package app.smsorganizer.feature.inbox

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.smsorganizer.core.domain.ObserveScheduled
import app.smsorganizer.core.domain.ScheduleMessage
import app.smsorganizer.core.domain.ScheduledEntry
import app.smsorganizer.core.domain.SimRepository
import app.smsorganizer.core.model.Sim
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** Why the last change from the Scheduled screen did not happen, for a few seconds (step 2.6b). */
enum class ScheduledNotice {
    /** The message had already been sent, cancelled or moved on by the time the change arrived. */
    NO_LONGER_PENDING,

    /** The store could not be written. */
    COULD_NOT_SAVE,
}

/**
 * The Scheduled screen (FR-M21, step 2.6b): what the user can still act on, and whether exact alarms are on.
 *
 * @property unreadable the list could not be read. **Not the same as empty**: after a lost Keystore key the list
 * *is* empty
 *   and cannot say why (docs/04 §4), and the screen says which it is.
 */
data class ScheduledUiState(
    val entries: List<ScheduledEntry> = emptyList(),
    val isLoading: Boolean = true,
    val unreadable: Boolean = false,
    val sims: List<Sim> = emptyList(),
    val exactAllowed: Boolean = true,
    val notice: ScheduledNotice? = null,
) {
    val isEmpty: Boolean get() = !isLoading && !unreadable && entries.isEmpty()
}

class ScheduledViewModel(
    observeScheduled: ObserveScheduled,
    private val scheduleMessage: ScheduleMessage,
    simRepository: SimRepository,
) : ViewModel() {
    private val exact = MutableStateFlow(scheduleMessage.canScheduleExact())
    private val notice = MutableStateFlow<ScheduledNotice?>(null)
    private val sims = MutableStateFlow<List<Sim>>(emptyList())

    init {
        viewModelScope.launch { sims.value = simRepository.activeSims() }
    }

    val uiState: StateFlow<ScheduledUiState> =
        combine(observeScheduled(), exact, notice, sims) { listing, exactAllowed, shown, activeSims ->
            ScheduledUiState(
                entries = listing.entries,
                isLoading = false,
                unreadable = listing.unreadable,
                sims = activeSims,
                exactAllowed = exactAllowed,
                notice = shown,
            )
        }.stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(SUBSCRIPTION_GRACE_MS),
            initialValue = ScheduledUiState(exactAllowed = exact.value),
        )

    /**
     * Read again when the screen is resumed: the user grants exact alarms on a system page and comes back here, and
     * nothing
     * is broadcast to this process that a screen could hear (the broadcast is the re-arm's, `ScheduledRearmReceiver`).
     */
    fun refreshExact() {
        exact.value = scheduleMessage.canScheduleExact()
    }

    /** Saves an edit. False from the use case means the message is no longer pending, which the user is told. */
    @Suppress("TooGenericExceptionCaught")
    fun onEdit(
        id: Long,
        body: String,
        fireAt: Long,
        subscriptionId: Int,
    ) {
        viewModelScope.launch {
            notice.value =
                try {
                    if (scheduleMessage.edit(
                            id,
                            body,
                            fireAt,
                            subscriptionId,
                        )
                    ) {
                        null
                    } else {
                        ScheduledNotice.NO_LONGER_PENDING
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    Log.w(TAG, "edit failed", failure)
                    ScheduledNotice.COULD_NOT_SAVE
                }
        }
    }

    /**
     * Cancels a message. **There is no undo, on purpose**: a cancelled message keeps its row and loses its text
     * (ADR-0024), so there is nothing to put back; the screen asks first instead.
     */
    @Suppress("TooGenericExceptionCaught")
    fun onCancel(id: Long) {
        viewModelScope.launch {
            notice.value =
                try {
                    if (scheduleMessage.cancel(id)) null else ScheduledNotice.NO_LONGER_PENDING
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    Log.w(TAG, "cancel failed", failure)
                    ScheduledNotice.COULD_NOT_SAVE
                }
        }
    }

    fun onNoticeDismissed() {
        notice.value = null
    }

    private companion object {
        const val TAG = "SmsOrg/Ui"
        const val SUBSCRIPTION_GRACE_MS = 5_000L
    }
}
