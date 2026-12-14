package app.smsorganizer.feature.conversation

import android.util.Log
import app.smsorganizer.core.domain.ArchiveConversation
import app.smsorganizer.core.domain.MuteConversation
import app.smsorganizer.core.domain.PinConversation
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * Pin, mute and archive the open thread (FR-M16, FR-M19, FR-M15, steps 2.5a and 2.5b).
 *
 * Both are **per conversation** and made at once. Archiving leaves the thread, and with it
 * there is nobody left to show an undo bar to: the way back is the Archived folder, one swipe
 * (TC-ARCH-03 is the swipe's). A write that fails is logged, with the stage and nothing else
 * (CLAUDE.md), and nothing else happens.
 */
internal class ConversationOrganise(
    private val scope: CoroutineScope,
    private val pin: PinConversation,
    private val mute: MuteConversation,
    private val archive: ArchiveConversation,
    private val threadId: Long,
) {
    fun setPinned(pinned: Boolean) = launch("pin") { pin(listOf(threadId), pinned) }

    fun setMuted(muted: Boolean) = launch("mute") { mute(listOf(threadId), muted) }

    fun archive() = launch("archive") { archive(listOf(threadId), archived = true) }

    @Suppress("TooGenericExceptionCaught")
    private fun launch(
        stage: String,
        work: suspend () -> Unit,
    ) {
        scope.launch {
            try {
                work()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                Log.w(TAG, "$stage failed", failure)
            }
        }
    }

    private companion object {
        const val TAG = "SmsOrg/Ui"
    }
}
