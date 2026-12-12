package app.smsorganizer.core.testing

import app.smsorganizer.core.classifier.SenderParser
import app.smsorganizer.core.domain.BlockedSenderRepository
import app.smsorganizer.core.model.SenderBlockKey
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * The blocked senders, for the modules that cannot see the real one: the
 * in-memory implementation lives in `core:data`, which `core:domain` and the
 * features may not depend on (docs/03 §1).
 *
 * [blockAddress] is the affordance the fake adds. A test blocks the way a user
 * does -- by naming an address that arrived -- so that what it sets up goes
 * through the same `SenderParser.blockKey` the code under test asks with, and a
 * test cannot accidentally agree with a bug by hand-building the key it expects.
 */
class FakeBlockedSenderRepository(
    blocked: Set<SenderBlockKey> = emptySet(),
) : BlockedSenderRepository {
    val blocked = MutableStateFlow(blocked)

    /** Every key [isBlocked] was asked about, in order. */
    val asked = mutableListOf<SenderBlockKey>()

    override fun observeBlocked(): Flow<Set<SenderBlockKey>> = this.blocked

    /** Set to make [isBlocked] throw, as a database that cannot be opened does. */
    var lookupFailure: Throwable? = null

    override suspend fun isBlocked(key: SenderBlockKey): Boolean {
        asked += key
        lookupFailure?.let { throw it }
        return key in blocked.value
    }

    override suspend fun block(key: SenderBlockKey) {
        blocked.value = blocked.value + key
    }

    override suspend fun unblock(key: SenderBlockKey) {
        blocked.value = blocked.value - key
    }

    /** Blocks whoever sent from [address], as `BlockSender` would. */
    fun blockAddress(address: String) {
        blocked.value = blocked.value + SenderParser.blockKey(address)
    }
}
