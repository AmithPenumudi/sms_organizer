package app.smsorganizer.core.data

import app.smsorganizer.core.domain.BlockedSenderRepository
import app.smsorganizer.core.model.SenderBlockKey
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * The blocked senders, held in the app's own process and nowhere else
 * (FR-M12, step 1.6d).
 *
 * **A block does not survive the process.** Since step 2.1 that is no longer
 * the app's behaviour -- `RoomBlockedSenderRepository` keeps blocks in the
 * encrypted database -- and this class is what the `benchmark` build uses, so
 * that the build which fabricates its own messages never opens the real
 * database (ADR-0006).
 *
 * A `StateFlow` and not a plain set: the inbox and the Blocked folder are
 * windows onto this (`ObserveInbox`, `ObserveBlocked`), so a block has to move
 * rows between two open lists with nothing re-opened. `update` rather than a
 * read and a write, because a notification action and a screen can block the
 * same sender at once.
 */
class InMemoryBlockedSenderRepository : BlockedSenderRepository {
    private val blocked = MutableStateFlow<Set<SenderBlockKey>>(emptySet())

    override fun observeBlocked(): Flow<Set<SenderBlockKey>> = blocked.asStateFlow()

    override suspend fun isBlocked(key: SenderBlockKey): Boolean = key in blocked.value

    override suspend fun block(key: SenderBlockKey) {
        blocked.update { it + key }
    }

    override suspend fun unblock(key: SenderBlockKey) {
        blocked.update { it - key }
    }
}
