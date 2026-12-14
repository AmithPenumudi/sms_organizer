package app.smsorganizer.feature.inbox

import android.util.Log
import app.smsorganizer.core.domain.ArchiveConversation
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Archiving and the offer to take it back (FR-M15, TC-ARCH-03, step 2.5a).
 *
 * **Made at once, and undone by writing the opposite.** There is no deferred write and no
 * window the archive waits out, which is what separates it from deleting (ADR-0009): the flag is
 * in this app's own database and can be put back exactly. The ten seconds below only decide how
 * long the *bar* is on screen; nothing depends on them. Do not copy the delete window's
 * machinery into this.
 *
 * A second archive while an offer is up **replaces** it, as [MoveOffer] does: the first stays
 * made and its undo is gone.
 */
internal class ArchiveOffer(
    private val scope: CoroutineScope,
    private val archive: ArchiveConversation,
    /** What this offer does: archives, in the inbox, or un-archives, in the Archived folder. Undo is the opposite. */
    private val toArchived: Boolean = true,
) {
    private val offered = MutableStateFlow<List<Long>?>(null)
    private var window: Job? = null

    /** What the undo bar says, or null when there is no offer. */
    val notice: Flow<ArchivedNotice?> = offered.map { ids -> ids?.let { ArchivedNotice(it.size) } }

    /** Does [toArchived] to [threadIds] and offers an undo. A write that fails offers nothing: nothing happened. */
    fun archive(threadIds: List<Long>) {
        if (threadIds.isEmpty()) return
        window?.cancel()
        window =
            scope.launch {
                if (!attempt { archive(threadIds, archived = toArchived) }) {
                    offered.value = null
                    return@launch
                }
                offered.value = threadIds
                withTimeoutOrNull(OFFER_MS) { awaitCancellation() }
                offered.value = null
            }
    }

    /** Puts the offered conversations back in the inbox, pins and all. */
    fun undo() {
        val threadIds = offered.value ?: return
        window?.cancel()
        window = null
        offered.value = null
        scope.launch { attempt { archive(threadIds, archived = !toArchived) } }
    }

    /** Whether the write went through. Cancellation is not a failure. */
    @Suppress("TooGenericExceptionCaught")
    private suspend fun attempt(write: suspend () -> Unit): Boolean =
        try {
            write()
            true
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            Log.w(TAG, "archive failed", failure)
            false
        }

    private companion object {
        const val TAG = "SmsOrg/Ui"
        const val OFFER_MS = 10_000L
    }
}
