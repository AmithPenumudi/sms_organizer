package app.smsorganizer.core.testing

import app.smsorganizer.core.domain.ScheduledMessageRepository
import app.smsorganizer.core.model.ScheduledMessage
import app.smsorganizer.core.model.ScheduledState
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map

/**
 * [ScheduledMessageRepository] in memory, with the failures a use-case test needs, and the same conditional
 * transitions the Room one has: a test of a double fire is only worth anything if the fake has one winner too.
 * The Room-backed one is tested on its own (`RoomScheduledMessageUnencryptedTest`).
 */
@Suppress("TooManyFunctions")
class FakeScheduledMessageRepository : ScheduledMessageRepository {
    val rows = mutableMapOf<Long, ScheduledMessage>()
    private var nextId = 1L

    /** Set to make every call throw, as an unreadable database does. */
    var failure: Throwable? = null

    /** Set to make [find] alone throw. */
    var findFailure: Throwable? = null

    /** Set to make a [transition] **to** this state throw, as a database that fails after a send does. */
    var failTransitionTo: ScheduledState? = null

    private fun check() {
        failure?.let { throw it }
    }

    override suspend fun add(
        address: String,
        body: String,
        subscriptionId: Int,
        fireAt: Long,
        createdAt: Long,
    ): Long {
        check()
        val id = nextId++
        rows[id] = ScheduledMessage(id, address, body, subscriptionId, fireAt, ScheduledState.PENDING, createdAt)
        changed()
        return id
    }

    override suspend fun edit(
        id: Long,
        body: String,
        fireAt: Long,
        subscriptionId: Int,
    ): Boolean {
        check()
        val row = rows[id]?.takeIf { it.state == ScheduledState.PENDING } ?: return false
        rows[id] = row.copy(body = body, fireAt = fireAt, subscriptionId = subscriptionId)
        changed()
        return true
    }

    override suspend fun find(id: Long): ScheduledMessage? {
        check()
        findFailure?.let { throw it }
        return rows[id]
    }

    override suspend fun pending(): List<ScheduledMessage> = inState(ScheduledState.PENDING)

    private val changes = MutableStateFlow(0)

    /** Re-emits whatever a test changed in [rows] directly: assigning into the map is not observable. */
    fun changed() {
        changes.value++
    }

    override fun observeActionable(): Flow<List<ScheduledMessage>> =
        changes.map {
            check()
            rows.values
                .filter {
                    it.state == ScheduledState.PENDING || it.state in DID_NOT_GO
                }.sortedWith(compareBy({ it.fireAt }, { it.id }))
        }

    override suspend fun sending(): List<ScheduledMessage> = inState(ScheduledState.SENDING)

    private fun inState(state: ScheduledState): List<ScheduledMessage> {
        check()
        return rows.values.filter { it.state == state }.sortedWith(compareBy({ it.fireAt }, { it.id }))
    }

    override suspend fun claim(
        id: Long,
        now: Long,
    ): Boolean {
        check()
        val row = rows[id]?.takeIf { it.state == ScheduledState.PENDING } ?: return false
        rows[id] = row.copy(state = ScheduledState.SENDING, claimedAt = now)
        changed()
        return true
    }

    override suspend fun transition(
        id: Long,
        from: ScheduledState,
        to: ScheduledState,
    ): Boolean {
        check()
        check(to != failTransitionTo) { "database unavailable" }
        val row = rows[id]?.takeIf { it.state == from } ?: return false
        // The same rule as the statement: a cancelled or sent message keeps its row and loses its text.
        rows[id] = row.copy(state = to, body = if (to.dropsText) "" else row.body)
        changed()
        return true
    }

    private val ScheduledState.dropsText get() = this == ScheduledState.CANCELLED || this == ScheduledState.SENT

    override suspend fun revive(
        id: Long,
        from: ScheduledState,
        fireAt: Long,
    ): Boolean {
        check()
        val row = rows[id]?.takeIf { it.state == from && from in DID_NOT_GO } ?: return false
        rows[id] = row.copy(state = ScheduledState.PENDING, fireAt = fireAt, claimedAt = null)
        changed()
        return true
    }

    override suspend fun discard(
        id: Long,
        from: ScheduledState,
    ): Boolean {
        check()
        rows[id]?.takeIf { it.state == from && from in DID_NOT_GO } ?: return false
        rows.remove(id)
        changed()
        return true
    }

    override suspend fun purgeFinalBefore(before: Long): Int {
        check()
        val gone = rows.values.filter { it.createdAt < before && it.state.isFinal }.map { it.id }
        gone.forEach(rows::remove)
        changed()
        return gone.size
    }

    private companion object {
        val DID_NOT_GO = setOf(ScheduledState.FAILED, ScheduledState.MISSED, ScheduledState.INTERRUPTED)
    }
}
