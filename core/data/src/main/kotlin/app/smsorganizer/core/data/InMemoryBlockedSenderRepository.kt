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
 * **A block does not survive the process.** docs/06 §1.6 says so in as many
 * words -- `sender_profile.blocked`, in memory until 2.1 adds the database --
 * and it is a decision rather than an oversight: the encrypted store and its
 * Keystore-wrapped key are a step of their own (`04-data-storage.md` §3, §4),
 * and writing blocks into the Telephony provider instead is not an option,
 * because the provider has no column for them and every other SMS app on the
 * phone would read whatever we put there.
 *
 * What that costs the user is worth stating plainly: block a spammer, reboot the
 * phone, and the next message from them notifies as if nothing had happened. The
 * messages are all still there -- a block hides, it never deletes -- so nothing
 * is lost but the setting. 2.1 replaces this class with a DAO and the set stops
 * forgetting.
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
