package app.smsorganizer.core.testing

import app.smsorganizer.core.domain.ConversationMetaRepository
import app.smsorganizer.core.model.ConversationOrganisation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map

/**
 * [ConversationMetaRepository] in memory, with the failures a use-case test needs. The
 * Room-backed one is tested on its own (`RoomConversationMetaUnencryptedTest`).
 */
class FakeConversationMetaRepository(
    organised: Map<Long, ConversationOrganisation> = emptyMap(),
) : ConversationMetaRepository {
    val organised = MutableStateFlow(organised)

    /** Every write asked for, in order: `pin`/`unpin`/`archive`/`unarchive` with its threads. */
    val writes = mutableListOf<Pair<String, List<Long>>>()

    val forgotten = mutableListOf<Long>()

    /** Set to make a write throw, as an unavailable database does. */
    var writeFailure: Throwable? = null

    /** Set to make [pinnedAmong] throw. */
    var readFailure: Throwable? = null

    override fun observeOrganised(): Flow<Map<Long, ConversationOrganisation>> =
        organised.map { all -> all.filterValues { it.pinned || it.archived || it.muted } }

    override suspend fun setPinned(
        threadIds: List<Long>,
        pinned: Boolean,
        now: Long,
    ) {
        writeFailure?.let { throw it }
        writes += (if (pinned) "pin" else "unpin") to threadIds
        organised.value =
            organised.value +
            threadIds.associateWith { id ->
                (organised.value[id] ?: ConversationOrganisation())
                    .copy(pinned = pinned, pinnedAt = if (pinned) now else null)
            }
    }

    override suspend fun setArchived(
        threadIds: List<Long>,
        archived: Boolean,
        now: Long,
    ) {
        writeFailure?.let { throw it }
        writes += (if (archived) "archive" else "unarchive") to threadIds
        organised.value =
            organised.value +
            threadIds.associateWith { id ->
                (organised.value[id] ?: ConversationOrganisation())
                    .copy(archived = archived, archivedAt = if (archived) now else null)
            }
    }

    override suspend fun setMuted(
        threadIds: List<Long>,
        muted: Boolean,
    ) {
        writeFailure?.let { throw it }
        writes += (if (muted) "mute" else "unmute") to threadIds
        organised.value =
            organised.value +
            threadIds.associateWith { id -> (organised.value[id] ?: ConversationOrganisation()).copy(muted = muted) }
    }

    /** Set to make [isMuted] throw, as an unreadable database does. */
    var muteReadFailure: Throwable? = null

    /** Every thread [isMuted] was asked about, in order. */
    val muteAsked = mutableListOf<Long>()

    override suspend fun isMuted(threadId: Long): Boolean {
        muteAsked += threadId
        muteReadFailure?.let { throw it }
        return organised.value[threadId]?.muted == true
    }

    /** Every thread [unarchiveOnArrival] was asked about, archived or not. */
    val arrivals = mutableListOf<Long>()

    /** Runs when [unarchiveOnArrival] is called, before it does anything: lets a test see what had happened by then. */
    var onArrival: () -> Unit = {}

    override suspend fun unarchiveOnArrival(threadId: Long) {
        onArrival()
        arrivals += threadId
        writeFailure?.let { throw it }
        organised.value[threadId]?.takeIf { it.archived }?.let {
            organised.value = organised.value + (threadId to it.copy(archived = false, archivedAt = null))
        }
    }

    override suspend fun pinnedAmong(threadIds: List<Long>): Set<Long> {
        readFailure?.let { throw it }
        return threadIds.filter { organised.value[it]?.pinned == true }.toSet()
    }

    override suspend fun forget(threadId: Long) {
        writeFailure?.let { throw it }
        forgotten += threadId
        organised.value = organised.value - threadId
    }
}
