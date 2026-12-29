package app.smsorganizer.feature.conversation

import android.util.Log
import app.smsorganizer.core.domain.RecipientBlockedException
import app.smsorganizer.core.domain.ScheduleMessage
import app.smsorganizer.core.model.ScheduleNotice
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/**
 * Schedule the draft for later instead of sending it now (FR-M21, step 2.6b).
 *
 * The same shape as sending: **the draft is cleared once it is safely stored**, and a write that failed keeps it,
 * with a
 * notice saying nothing was scheduled -- the user's words must not be lost to a failure, and must not be left in the
 * box
 * after a success (a second tap would schedule them twice). The stage is logged, never the words or the recipient.
 */
internal class ScheduleFromDraft(
    private val scope: CoroutineScope,
    private val scheduleMessage: ScheduleMessage,
) {
    private val shown = MutableStateFlow<ScheduleNotice?>(null)

    val notice: StateFlow<ScheduleNotice?> get() = shown

    fun canScheduleExact(): Boolean = scheduleMessage.canScheduleExact()

    /** Returns true when it was stored, so the caller clears the draft only then. */
    @Suppress("TooGenericExceptionCaught")
    fun schedule(
        recipient: String,
        body: String,
        subscriptionId: Int,
        fireAt: Long,
        onStored: () -> Unit,
    ) {
        scope.launch {
            val id =
                try {
                    scheduleMessage.schedule(recipient, body, subscriptionId, fireAt)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (blocked: RecipientBlockedException) {
                    shown.value = ScheduleNotice.RecipientBlocked
                    return@launch
                } catch (failure: Exception) {
                    Log.w(TAG, "schedule failed", failure)
                    null
                }
            if (id == null) {
                shown.value = ScheduleNotice.Failed
            } else {
                onStored()
                shown.value = ScheduleNotice.Scheduled(fireAt)
            }
        }
    }

    /** A send or a retry was refused because the contact is blocked (step 2.19): said in the same place. */
    fun recipientBlocked() {
        shown.value = ScheduleNotice.RecipientBlocked
    }

    fun dismiss() {
        shown.value = null
    }

    private companion object {
        const val TAG = "SmsOrg/Ui"
    }
}
