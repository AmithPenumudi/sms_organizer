package app.smsorganizer.feature.conversation

import android.util.Log
import app.smsorganizer.core.domain.AutoClean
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

    @Suppress("TooGenericExceptionCaught")
    private fun block(
        address: String,
        onBlocked: () -> Unit,
    ) {
        scope.launch {
            try {
                blockSender(address)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                Log.w(TAG, "block failed: ${failure.javaClass.simpleName}")
                return@launch
            }
            // Leaving the screen ends this scope, so only once the block is stored.
            onBlocked()
        }
    }

    private companion object {
        const val TAG = "SmsOrg/Ui"
    }
}
