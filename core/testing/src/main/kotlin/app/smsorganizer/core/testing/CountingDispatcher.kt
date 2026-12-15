package app.smsorganizer.core.testing

import kotlinx.coroutines.CoroutineDispatcher
import kotlin.coroutines.CoroutineContext

/**
 * Runs what it is given at once, on the caller's thread, and **counts it**: proof that work was handed to the
 * dispatcher it was given and not done where the caller stood (docs/10 §4, the main-thread rule).
 */
class CountingDispatcher : CoroutineDispatcher() {
    var dispatched = 0
        private set

    override fun dispatch(
        context: CoroutineContext,
        block: Runnable,
    ) {
        dispatched++
        block.run()
    }
}
