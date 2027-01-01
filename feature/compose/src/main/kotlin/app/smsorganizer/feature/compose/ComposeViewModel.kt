package app.smsorganizer.feature.compose

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.smsorganizer.core.domain.ContactRepository
import app.smsorganizer.core.domain.RecipientBlockedException
import app.smsorganizer.core.domain.ScheduleMessage
import app.smsorganizer.core.domain.SendAttempt
import app.smsorganizer.core.domain.SendMessage
import app.smsorganizer.core.domain.SimRepository
import app.smsorganizer.core.model.Message
import app.smsorganizer.core.model.ScheduleNotice
import app.smsorganizer.core.model.Sim
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Holds a message being written to somebody new (docs/03 §2), and sends it.
 *
 * One `MutableStateFlow` rather than the conversation screen's `combine`,
 * because there is nothing to combine: no thread is being observed, and every
 * field is something the user typed or the intent pre-filled. The SIMs are the
 * one exception, read once at the start the way the conversation screen reads
 * them.
 *
 * @param address who the message is for, from a `SENDTO` (FR-M8), or null when
 *   the user started it from the inbox and will type one.
 * @param body what another app wants sent -- shared text, or the `body` of an
 *   `smsto:` URI -- or null.
 */
@Suppress("TooManyFunctions") // One function per thing the screen can ask.
class ComposeViewModel(
    private val sendMessage: SendMessage,
    private val simRepository: SimRepository,
    private val scheduleMessage: ScheduleMessage,
    private val contacts: ContactRepository,
    address: String?,
    body: String?,
) : ViewModel() {
    private val state =
        MutableStateFlow(
            ComposeUiState(
                recipient = address.orEmpty(),
                draft = body.orEmpty(),
            ),
        )

    val uiState: StateFlow<ComposeUiState> = state.asStateFlow()

    private val sent = MutableStateFlow<Long?>(null)

    /**
     * The thread a sent message landed in, for the screen to open, or null when
     * nothing has been sent yet.
     *
     * The thread id comes back from `SendMessage` rather than being worked out
     * here: the provider owns the canonical-address table that decides which
     * thread an address belongs to, so it is the only thing that can say
     * whether this message started a new thread or joined one the user already
     * had with that number.
     */
    val sentThreadId: StateFlow<Long?> = sent.asStateFlow()

    init {
        // Once per screen, as on the conversation screen: a SIM changing means
        // the user opened the SIM tray, which they cannot do from here
        // (`SimRepository`).
        viewModelScope.launch {
            val sims = simRepository.activeSims()
            state.update { current ->
                current.copy(sims = sims, sendingSubscriptionId = defaultSubscription(sims))
            }
        }
    }

    fun onRecipientChange(text: String) {
        state.update { it.copy(recipient = text, contactPickFailed = false, sendFailure = null) }
    }

    /**
     * The system contact picker answered with [uri] (FR-M7, step 2.44), or null when no app could show it. When
     * there is no number to be had, what was typed stays and the screen says so.
     */
    fun onContactPicked(uri: String?) {
        viewModelScope.launch {
            val number = uri?.let { contacts.numberAt(it) }
            if (number == null) state.update { it.copy(contactPickFailed = true) } else onRecipientChange(number)
        }
    }

    fun onDraftChange(text: String) {
        state.update { it.copy(draft = text, sendFailure = null) }
    }

    fun onSelectSim(subscriptionId: Int) {
        state.update { it.copy(sendingSubscriptionId = subscriptionId) }
    }

    /**
     * Sends what has been written, then reports the thread it landed in.
     *
     * The draft is cleared before the send, as on the conversation screen: the
     * row exists from the moment `SendMessage` has written it, so leaving the
     * words in the box would show them twice and invite a second send of the
     * same message. The guard above is what keeps that from losing anything --
     * without it, a press with nothing to send would clear the box on its way
     * past.
     *
     * A send that fails says so here (step 2.33). Where nothing was stored the words come back; where the row is
     * stored and marked failed they stay in it, and the screen offers to open it, where its Retry is.
     */
    @Suppress("TooGenericExceptionCaught")
    fun onSend() {
        val current = state.value
        if (!current.canSend) return

        val recipient = current.recipient
        val body = current.draft
        val subscriptionId = current.sendingSubscriptionId
        state.update { it.copy(draft = "", sendFailure = null) }

        viewModelScope.launch {
            try {
                report(sendMessage.attempt(recipient, body, subscriptionId), body)
            } catch (failure: Exception) {
                // Stage and exception only: never the recipient, the words or
                // the SIM (CLAUDE.md).
                Log.w(TAG, "send failed", failure)
                state.update {
                    it.copy(draft = it.draft.ifEmpty { body }, sendFailure = SendFailure.NothingSaved)
                }
            }
        }
    }

    /**
     * The clock beside send (FR-M21, step 2.6b): stores the message to go at [fireAt] and clears the box **once it is
     * stored**. A write that fails keeps the words and says so. Nothing is opened afterwards: there is no thread until
     * the message fires, and the Scheduled screen holds it until then.
     */
    @Suppress("TooGenericExceptionCaught")
    fun onSchedule(fireAt: Long) {
        val current = state.value
        if (!current.canSend) return

        viewModelScope.launch {
            val id =
                try {
                    scheduleMessage.schedule(current.recipient, current.draft, current.sendingSubscriptionId, fireAt)
                } catch (_: RecipientBlockedException) {
                    state.update { it.copy(scheduleNotice = ScheduleNotice.RecipientBlocked) }
                    return@launch
                } catch (failure: Exception) {
                    // Stage and exception only: never the recipient, the words or the SIM (CLAUDE.md).
                    Log.w(TAG, "schedule failed", failure)
                    null
                }
            state.update {
                if (id == null) {
                    it.copy(scheduleNotice = ScheduleNotice.Failed)
                } else {
                    it.copy(draft = "", scheduleNotice = ScheduleNotice.Scheduled(fireAt))
                }
            }
        }
    }

    /** Whether a message armed now would fire at its exact time (FR-M21, ADR-0024). */
    fun canScheduleExact(): Boolean = scheduleMessage.canScheduleExact()

    fun onScheduleNoticeDismissed() {
        state.update { it.copy(scheduleNotice = null) }
    }

    /** Opens the thread holding the message that failed. */
    fun onOpenFailed() {
        sent.value = (state.value.sendFailure as? SendFailure.Stored)?.threadId ?: return
    }

    private fun report(
        attempt: SendAttempt,
        body: String,
    ) {
        when (attempt) {
            is SendAttempt.Handed -> {
                sent.value = attempt.stored.threadId
            }

            is SendAttempt.Refused -> {
                // Stage and exception only (CLAUDE.md).
                Log.w(TAG, "send failed", attempt.cause)
                val failure = SendFailure.Stored(attempt.stored.threadId, retryNow = attempt.recorded)
                state.update { it.copy(sendFailure = failure) }
            }

            // Refused before anything was stored (step 2.19): the words come back and the screen says why.
            SendAttempt.BlockedRecipient -> {
                state.update { it.copy(draft = body, scheduleNotice = ScheduleNotice.RecipientBlocked) }
            }

            SendAttempt.NothingToSend -> {
                Unit
            }
        }
    }

    /** Called once the screen has opened the thread, so it is not opened twice. */
    fun onThreadOpened() {
        sent.value = null
    }

    /**
     * Which SIM a message to somebody new goes out on (FR-M4).
     *
     * With fewer than two SIMs there is nothing to choose and nothing to say:
     * [Message.UNKNOWN_SUBSCRIPTION] lets the platform use its own default.
     *
     * With two, the first in slot order. The conversation screen can do better
     * -- it defaults to the SIM the thread last used -- but there is no thread
     * here and so no history to read. Remembering the user's own last choice
     * needs somewhere to persist it, which is step 1.8.
     */
    private fun defaultSubscription(sims: List<Sim>): Int =
        if (sims.size < 2) {
            Message.UNKNOWN_SUBSCRIPTION
        } else {
            sims.first().subscriptionId
        }

    private companion object {
        const val TAG = "SmsOrg/Tx"
    }
}
