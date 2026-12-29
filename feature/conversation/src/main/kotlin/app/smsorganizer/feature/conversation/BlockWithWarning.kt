package app.smsorganizer.feature.conversation

import android.util.Log
import app.smsorganizer.core.domain.AutoClean
import app.smsorganizer.core.domain.BlockResult
import app.smsorganizer.core.domain.BlockSender
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlin.coroutines.cancellation.CancellationException

/** A block waiting to be confirmed. [impact] is null when the messages could not be counted. */
internal data class BlockWarning(
    val address: String,
    val impact: AutoClean.BlockImpact?,
)

/**
 * Block, with the owner's condition on it (step 2.29, ADR-0053): where auto-clean would go on to delete the
 * sender's messages, the user is told how many **before** anything is blocked. Where it would not, Block is as it
 * was. A count that fails warns without a number: blocking unannounced is the one thing it must not do.
 */
internal class BlockWithWarning(
    private val scope: CoroutineScope,
    private val blockSender: BlockSender,
    private val impactOf: suspend (String) -> AutoClean.BlockImpact?,
) {
    val warning = MutableStateFlow<BlockWarning?>(null)

    /**
     * The block was refused because a message is scheduled to this person (step 2.19, ADR-0047): its dialog is open.
     * **The refusal comes before the warning**: a block that cannot happen must not first ask the user to confirm
     * deletions that will not occur (step 2.29 meeting 2.19). It is asked again at confirmation, because a message can
     * be scheduled while the warning is up.
     */
    val refused = MutableStateFlow(false)

    private var counting: Job? = null

    /** Blocks at once when nothing would be deleted; otherwise puts the warning up and blocks nothing yet. */
    @Suppress("TooGenericExceptionCaught", "SwallowedException")
    fun ask(
        address: String,
        onBlocked: () -> Unit,
    ) {
        // A second tap while the first is still being counted is the same question.
        if (counting?.isActive == true) return
        counting =
            scope.launch {
                if (blockSender.wouldRefuse(address)) {
                    refused.value = true
                    return@launch
                }
                val found =
                    try {
                        BlockWarning(address, impactOf(address) ?: return@launch block(address, onBlocked))
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (failure: Exception) {
                        // The stage and nothing else: the address is not to be logged (CLAUDE.md).
                        Log.w(TAG, "blockImpact failed: ${failure.javaClass.simpleName}")
                        BlockWarning(address, impact = null)
                    }
                warning.value = found
            }
    }

    fun confirm(onBlocked: () -> Unit) {
        val asked = warning.value ?: return
        warning.value = null
        block(asked.address, onBlocked)
    }

    fun cancel() {
        warning.value = null
    }

    /** The refusal dialog was acknowledged. */
    fun dismissRefused() {
        refused.value = false
    }

    @Suppress("TooGenericExceptionCaught")
    private fun block(
        address: String,
        onBlocked: () -> Unit,
    ) {
        scope.launch {
            val result =
                try {
                    blockSender(address)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (failure: Exception) {
                    Log.w(TAG, "block failed: ${failure.javaClass.simpleName}")
                    return@launch
                }
            when (result) {
                // Leaving the screen ends this scope, so only once the block is stored.
                BlockResult.Blocked -> onBlocked()

                // Refused after the warning was confirmed (a message was scheduled meanwhile): nothing was blocked, so
                // the screen stays and says why. It must NOT leave as though the block had happened.
                BlockResult.RefusedPending -> refused.value = true
            }
        }
    }

    private companion object {
        const val TAG = "SmsOrg/Ui"
    }
}
