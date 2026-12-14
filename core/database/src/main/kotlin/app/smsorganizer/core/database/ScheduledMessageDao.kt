package app.smsorganizer.core.database

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query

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

    /** The one conditional transition every other state change is a case of. */
    @Query("UPDATE scheduled_message SET state = :to WHERE id = :id AND state = :from")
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
            "state IN ('SENT', 'CANCELLED', 'FAILED', 'MISSED')",
    )
    suspend fun purgeFinalBefore(before: Long): Int
}
