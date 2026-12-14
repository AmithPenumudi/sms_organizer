package app.smsorganizer.core.data

import app.smsorganizer.core.database.AppDatabase
import app.smsorganizer.core.database.ScheduledMessageEntity
import app.smsorganizer.core.domain.ScheduledMessageRepository
import app.smsorganizer.core.model.ScheduledMessage
import app.smsorganizer.core.model.ScheduledState
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

/**
 * [ScheduledMessageRepository] over `scheduled_message` in the encrypted database (step 2.6, ADR-0024). Nothing is
 * caught here: each caller decides what an unreadable store costs, and a scheduled message that silently was not
 * there is the failure this step exists to avoid.
 *
 * [database] is a function for the reason [RoomLabelRepository] explains.
 */
@Suppress("TooManyFunctions")
class RoomScheduledMessageRepository(
    private val database: () -> AppDatabase,
    private val io: CoroutineDispatcher,
) : ScheduledMessageRepository {
    override suspend fun add(
        address: String,
        body: String,
        subscriptionId: Int,
        fireAt: Long,
        createdAt: Long,
    ): Long =
        withContext(io) {
            database().scheduledMessages().insert(
                ScheduledMessageEntity(
                    address = address,
                    body = body,
                    subId = subscriptionId,
                    fireAt = fireAt,
                    state = ScheduledState.PENDING.name,
                    createdAt = createdAt,
                ),
            )
        }

    override suspend fun edit(
        id: Long,
        body: String,
        fireAt: Long,
        subscriptionId: Int,
    ): Boolean = withContext(io) { database().scheduledMessages().edit(id, body, fireAt, subscriptionId) > 0 }

    override suspend fun find(id: Long): ScheduledMessage? =
        withContext(io) { database().scheduledMessages().find(id)?.toModel() }

    override suspend fun pending(): List<ScheduledMessage> = inState(ScheduledState.PENDING)

    override fun observeActionable(): Flow<List<ScheduledMessage>> =
        flow { emitAll(database().scheduledMessages().observeActionable()) }
            .map { rows -> rows.map { it.toModel() } }
            .flowOn(io)

    override suspend fun sending(): List<ScheduledMessage> = inState(ScheduledState.SENDING)

    private suspend fun inState(state: ScheduledState) =
        withContext(io) { database().scheduledMessages().inState(state.name).map { it.toModel() } }

    override suspend fun claim(
        id: Long,
        now: Long,
    ): Boolean = withContext(io) { database().scheduledMessages().claim(id, now) > 0 }

    override suspend fun transition(
        id: Long,
        from: ScheduledState,
        to: ScheduledState,
    ): Boolean = withContext(io) { database().scheduledMessages().transition(id, from.name, to.name) > 0 }

    override suspend fun revive(
        id: Long,
        from: ScheduledState,
        fireAt: Long,
    ): Boolean = withContext(io) { database().scheduledMessages().revive(id, from.name, fireAt) > 0 }

    override suspend fun discard(
        id: Long,
        from: ScheduledState,
    ): Boolean = withContext(io) { database().scheduledMessages().discard(id, from.name) > 0 }

    override suspend fun purgeFinalBefore(before: Long): Int =
        withContext(io) { database().scheduledMessages().purgeFinalBefore(before) }

    private fun ScheduledMessageEntity.toModel() =
        ScheduledMessage(
            id = id,
            address = address,
            body = body,
            subscriptionId = subId,
            fireAt = fireAt,
            // A state this build does not know is a row written by a later one: it is never fired here.
            state = ScheduledState.entries.firstOrNull { it.name == state } ?: ScheduledState.FAILED,
            createdAt = createdAt,
            claimedAt = claimedAt,
        )
}
