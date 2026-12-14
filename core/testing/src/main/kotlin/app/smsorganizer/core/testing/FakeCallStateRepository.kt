package app.smsorganizer.core.testing

import app.smsorganizer.core.domain.CallStateRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow

/** A phone whose call state a test sets, and which counts how often it was asked to re-read. */
class FakeCallStateRepository(
    initial: Boolean = false,
) : CallStateRepository {
    val state = MutableStateFlow(initial)

    var refreshes = 0
        private set

    override val inCall: Flow<Boolean> get() = state

    override fun refresh() {
        refreshes++
    }
}
