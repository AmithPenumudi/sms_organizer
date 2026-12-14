package app.smsorganizer.core.database

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

/**
 * The statements behind a scheduled send (step 2.6). **Every state change is conditional on the state it
 * expects** (`WHERE ... AND state = :from`), and returns how many rows it changed: the caller that changed
 * a row is the one that owns the transition. That is how a double fire sends once and how a cancel that
 * races a fire has one winner (ADR-0024 decision 4).
 */
@Dao
interface ScheduledMessageDao {
    @Insert
    suspend fun insert(row: ScheduledMessageEntity): Long

    @Query("SELECT * FROM scheduled_message WHERE id = :id")
    suspend fun find(id: Long): ScheduledMessageEntity?

    /** What the Scheduled screen lists: the messages the user can still act on, in the order they will fire. */
    @Query(
        "SELECT * FROM scheduled_message " +
            "WHERE state IN ('PENDING', 'FAILED', 'MISSED', 'INTERRUPTED') ORDER BY fire_at, id",
    )
    fun observeActionable(): Flow<List<ScheduledMessageEntity>>

    @Query("SELECT * FROM scheduled_message WHERE state = :state ORDER BY fire_at, id")
    suspend fun inState(state: String): List<ScheduledMessageEntity>

    /** Edits a message that has not fired. 0 rows means it is no longer pending. */
    @Query(
        "UPDATE scheduled_message SET body = :body, fire_at = :fireAt, sub_id = :subId " +
            "WHERE id = :id AND state = 'PENDING'",
    )
    suspend fun edit(
        id: Long,
        body: String,
        fireAt: Long,
        subId: Int,
    ): Int

    /**
     * The one conditional transition every other state change is a case of.
     *
     * **A message that is cancelled or sent loses its text in the same statement** (ADR-0024, a tombstone and not
     * a message): the row stays, so an absent row never means "sent", and the body goes, because the user decided
     * against it or the provider already holds it. A message that failed or was missed keeps its text: there is
     * still something the user can do with it.
     */
    @Query(
        "UPDATE scheduled_message SET state = :to, " +
            "body = CASE WHEN :to IN ('CANCELLED', 'SENT') THEN '' ELSE body END " +
            "WHERE id = :id AND state = :from",
    )
    suspend fun transition(
        id: Long,
        from: String,
        to: String,
    ): Int

    /** The fire's claim: `PENDING` to `SENDING`, stamped, in one statement. 0 rows means someone else has it. */
    @Query("UPDATE scheduled_message SET state = 'SENDING', claimed_at = :now WHERE id = :id AND state = 'PENDING'")
    suspend fun claim(
        id: Long,
        now: Long,
    ): Int

    /** Final rows older than [before] go: they were kept only so an absent row never means "sent". */
    @Query(
        "DELETE FROM scheduled_message WHERE created_at < :before AND " +
            "state IN ('SENT', 'CANCELLED', 'FAILED', 'MISSED', 'INTERRUPTED')",
    )
    suspend fun purgeFinalBefore(before: Long): Int

    /**
     * The user's own go-ahead for a message that did not go (step 2.6c): `FAILED`, `MISSED` or `INTERRUPTED` back to
     * `PENDING` at [fireAt], **only from the state the screen showed** and only from those three. One conditional
     * statement, so a double tap revives once and a message that has since been discarded is not brought back.
     */
    @Query(
        "UPDATE scheduled_message SET state = 'PENDING', fire_at = :fireAt, claimed_at = NULL " +
            "WHERE id = :id AND state = :from AND state IN ('FAILED', 'MISSED', 'INTERRUPTED')",
    )
    suspend fun revive(
        id: Long,
        from: String,
        fireAt: Long,
    ): Int

    /** Deletes a message that did not go, **with its text**, only from the state the screen showed and only from
     * those three. */
    @Query(
        "DELETE FROM scheduled_message " +
            "WHERE id = :id AND state = :from AND state IN ('FAILED', 'MISSED', 'INTERRUPTED')",
    )
    suspend fun discard(
        id: Long,
        from: String,
    ): Int
}
