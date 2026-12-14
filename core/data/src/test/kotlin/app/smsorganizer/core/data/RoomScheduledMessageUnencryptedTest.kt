package app.smsorganizer.core.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.cash.turbine.test
import app.smsorganizer.core.database.AppDatabase
import app.smsorganizer.core.database.buildAppDatabase
import app.smsorganizer.core.model.ScheduledState
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * [RoomScheduledMessageRepository] on **UNENCRYPTED** Room (docs/07 §3.18, step 2.6a): the statements behind a
 * scheduled send. **Every transition is conditional**, so the one that changed a row owns it -- the whole of why a
 * double fire sends once. Green here is "the SQL is right", never "SQLCipher works" (row 2.6-a).
 */
@RunWith(RobolectricTestRunner::class)
class RoomScheduledMessageUnencryptedTest {
    private lateinit var database: AppDatabase
    private lateinit var repo: RoomScheduledMessageRepository

    @Before
    fun open() {
        database =
            buildAppDatabase(
                ApplicationProvider.getApplicationContext<Context>(),
                name = "scheduled.db",
                openHelperFactory = null,
            )
        repo = RoomScheduledMessageRepository({ database }, Dispatchers.Unconfined)
    }

    @After
    fun close() = database.close()

    private suspend fun add(
        fireAt: Long = 1_000,
        createdAt: Long = 10,
        body: String = "hello",
    ) = repo.add("+919876500000", body, 3, fireAt, createdAt)

    @Test
    fun `a message is stored pending and read back whole`() =
        runBlocking<Unit> {
            val id = add(fireAt = 5_000, createdAt = 77)

            val row = repo.find(id)!!
            assertThat(row.address).isEqualTo("+919876500000")
            assertThat(row.body).isEqualTo("hello")
            assertThat(row.subscriptionId).isEqualTo(3)
            assertThat(row.fireAt).isEqualTo(5_000)
            assertThat(row.createdAt).isEqualTo(77)
            assertThat(row.state).isEqualTo(ScheduledState.PENDING)
            assertThat(row.claimedAt).isNull()
        }

    @Test
    fun `ids are distinct and a message that is not there is null`() =
        runBlocking<Unit> {
            assertThat(add()).isNotEqualTo(add())
            assertThat(repo.find(999)).isNull()
        }

    @Test
    fun `pending messages come back in the order they will fire`() =
        runBlocking<Unit> {
            val late = add(fireAt = 3_000)
            val soon = add(fireAt = 1_000)
            val sameTime = add(fireAt = 1_000)

            assertThat(repo.pending().map { it.id }).containsExactly(soon, sameTime, late).inOrder()
        }

    @Test
    fun `edit changes text, time and SIM of a pending message and of nothing else`() =
        runBlocking<Unit> {
            val id = add()

            assertThat(repo.edit(id, "new", 9_000, 5)).isTrue()
            val row = repo.find(id)!!
            assertThat(row.body).isEqualTo("new")
            assertThat(row.fireAt).isEqualTo(9_000)
            assertThat(row.subscriptionId).isEqualTo(5)
            assertThat(row.address).isEqualTo("+919876500000")

            repo.transition(id, ScheduledState.PENDING, ScheduledState.SENT)
            assertThat(repo.edit(id, "too late", 1, 1)).isFalse()
            // Not edited, and the text it had when it was sent is gone (a tombstone, ADR-0024).
            assertThat(repo.find(id)!!.body).isEmpty()
        }

    @Test
    fun `only one caller can claim a message`() =
        runBlocking<Unit> {
            val id = add()

            assertThat(repo.claim(id, now = 123)).isTrue()
            assertThat(repo.claim(id, now = 456)).isFalse()

            val row = repo.find(id)!!
            assertThat(row.state).isEqualTo(ScheduledState.SENDING)
            assertThat(row.claimedAt).isEqualTo(123)
            assertThat(repo.sending().map { it.id }).containsExactly(id)
            assertThat(repo.pending()).isEmpty()
        }

    @Test
    fun `a message that is not pending cannot be claimed`() =
        runBlocking<Unit> {
            val id = add()
            repo.transition(id, ScheduledState.PENDING, ScheduledState.CANCELLED)

            assertThat(repo.claim(id, 1)).isFalse()
            assertThat(repo.find(id)!!.state).isEqualTo(ScheduledState.CANCELLED)
        }

    @Test
    fun `a transition happens only from the state it names`() =
        runBlocking<Unit> {
            val id = add()

            assertThat(repo.transition(id, ScheduledState.SENDING, ScheduledState.SENT)).isFalse()
            assertThat(repo.find(id)!!.state).isEqualTo(ScheduledState.PENDING)

            assertThat(repo.transition(id, ScheduledState.PENDING, ScheduledState.CANCELLED)).isTrue()
            assertThat(repo.transition(id, ScheduledState.PENDING, ScheduledState.CANCELLED)).isFalse()
            assertThat(repo.transition(404, ScheduledState.PENDING, ScheduledState.CANCELLED)).isFalse()
        }

    @Test
    fun `a cancelled or sent message keeps its row and loses its text in the same statement`() =
        runBlocking<Unit> {
            val cancelled = add(body = "secret one")
            val sent = add(body = "secret two")
            repo.transition(cancelled, ScheduledState.PENDING, ScheduledState.CANCELLED)
            repo.claim(sent, 1)
            repo.transition(sent, ScheduledState.SENDING, ScheduledState.SENT)

            assertThat(repo.find(cancelled)!!.body).isEmpty()
            assertThat(repo.find(sent)!!.body).isEmpty()
            assertThat(repo.find(cancelled)!!.state).isEqualTo(ScheduledState.CANCELLED)
            // The text is gone from the file, not only from the model.
            val remaining =
                database.openHelper.readableDatabase.query("SELECT body FROM scheduled_message").use { cursor ->
                    buildList { while (cursor.moveToNext()) add(cursor.getString(0)) }
                }
            assertThat(remaining).containsExactly("", "")
        }

    @Test
    fun `a failed or missed message keeps its text`() =
        runBlocking<Unit> {
            val failed = add(body = "retry me")
            repo.claim(failed, 1)
            repo.transition(failed, ScheduledState.SENDING, ScheduledState.FAILED)
            val missed = add(body = "send me now")
            repo.transition(missed, ScheduledState.PENDING, ScheduledState.MISSED)

            assertThat(repo.find(failed)!!.body).isEqualTo("retry me")
            assertThat(repo.find(missed)!!.body).isEqualTo("send me now")
        }

    @Test
    fun `a transition that does not happen clears nothing`() =
        runBlocking<Unit> {
            val id = add(body = "still pending")

            assertThat(repo.transition(id, ScheduledState.SENDING, ScheduledState.SENT)).isFalse()

            assertThat(repo.find(id)!!.body).isEqualTo("still pending")
        }

    @Test
    fun `moving a message to sending by transition keeps its text too`() =
        runBlocking<Unit> {
            val id = add(body = "in flight")

            repo.transition(id, ScheduledState.PENDING, ScheduledState.SENDING)

            assertThat(repo.find(id)!!.body).isEqualTo("in flight")
        }

    @Test
    fun `a message that is sending keeps its text until it is sent`() =
        runBlocking<Unit> {
            val id = add(body = "in flight")

            repo.claim(id, 1)

            assertThat(repo.find(id)!!.body).isEqualTo("in flight")
        }

    @Test
    fun `the actionable list is pending failed and missed, in firing order, and nothing else`() =
        runBlocking<Unit> {
            val late = add(fireAt = 3_000)
            val missed = add(fireAt = 1_000)
            val failed = add(fireAt = 2_000)
            val cancelled = add(fireAt = 4_000)
            val sent = add(fireAt = 5_000)
            val sending = add(fireAt = 6_000)
            repo.transition(missed, ScheduledState.PENDING, ScheduledState.MISSED)
            repo.transition(failed, ScheduledState.PENDING, ScheduledState.FAILED)
            repo.transition(cancelled, ScheduledState.PENDING, ScheduledState.CANCELLED)
            repo.transition(sent, ScheduledState.PENDING, ScheduledState.SENT)
            repo.claim(sending, now = 9)

            assertThat(repo.observeActionable().first().map { it.id }).containsExactly(missed, failed, late).inOrder()
        }

    @Test
    fun `the actionable list follows a cancel without being asked again`() =
        runBlocking<Unit> {
            val id = add()

            repo.observeActionable().test {
                assertThat(awaitItem().map { it.id }).containsExactly(id)
                repo.transition(id, ScheduledState.PENDING, ScheduledState.CANCELLED)
                assertThat(awaitItem()).isEmpty()
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `the actionable list follows an edit of the time`() =
        runBlocking<Unit> {
            val first = add(fireAt = 1_000)
            val second = add(fireAt = 2_000)

            repo.observeActionable().test {
                assertThat(awaitItem().map { it.id }).containsExactly(first, second).inOrder()
                repo.edit(first, "hello", 9_000, 3)
                assertThat(awaitItem().map { it.id }).containsExactly(second, first).inOrder()
                cancelAndIgnoreRemainingEvents()
            }
        }

    private suspend fun inState(
        state: ScheduledState,
        fireAt: Long = 1_000,
    ): Long {
        val id = add(fireAt = fireAt)
        if (state != ScheduledState.PENDING) repo.transition(id, ScheduledState.PENDING, state)
        return id
    }

    @Test
    fun `an interrupted message is listed to be acted on, with its text`() =
        runBlocking<Unit> {
            val id = inState(ScheduledState.INTERRUPTED)

            assertThat(repo.observeActionable().first().map { it.id }).containsExactly(id)
            assertThat(repo.find(id)!!.body).isEqualTo("hello")
        }

    @Test
    fun `reviving puts a message that did not go back to pending at the new time, from the state named`() =
        runBlocking<Unit> {
            for (from in listOf(ScheduledState.FAILED, ScheduledState.MISSED, ScheduledState.INTERRUPTED)) {
                val id = inState(from, fireAt = 1_000)

                assertThat(repo.revive(id, from, fireAt = 9_000)).isTrue()

                val row = repo.find(id)!!
                assertThat(row.state).isEqualTo(ScheduledState.PENDING)
                assertThat(row.fireAt).isEqualTo(9_000)
                assertThat(row.body).isEqualTo("hello")
                assertThat(row.claimedAt).isNull()
            }
        }

    @Test
    fun `reviving a message that was claimed clears the claim, so it is not mistaken for a send in flight`() =
        runBlocking<Unit> {
            val id = add(fireAt = 1_000)
            repo.claim(id, now = 500)
            repo.transition(id, ScheduledState.SENDING, ScheduledState.INTERRUPTED)
            assertThat(repo.find(id)!!.claimedAt).isEqualTo(500)

            assertThat(repo.revive(id, ScheduledState.INTERRUPTED, fireAt = 9_000)).isTrue()

            assertThat(repo.find(id)!!.claimedAt).isNull()
        }

    @Test
    fun `reviving from the wrong state changes nothing, so a stale tap does nothing`() =
        runBlocking<Unit> {
            val id = inState(ScheduledState.MISSED)

            assertThat(repo.revive(id, ScheduledState.FAILED, fireAt = 9_000)).isFalse()

            assertThat(repo.find(id)!!.state).isEqualTo(ScheduledState.MISSED)
            assertThat(repo.find(id)!!.fireAt).isEqualTo(1_000)
        }

    @Test
    fun `a message that went, or was cancelled, or is in flight, cannot be revived`() =
        runBlocking<Unit> {
            for (state in listOf(ScheduledState.SENT, ScheduledState.CANCELLED, ScheduledState.SENDING)) {
                val id = inState(state)
                assertThat(repo.revive(id, state, fireAt = 9_000)).isFalse()
                assertThat(repo.find(id)!!.state).isEqualTo(state)
            }
            val pending = inState(ScheduledState.PENDING)
            assertThat(repo.revive(pending, ScheduledState.PENDING, fireAt = 9_000)).isFalse()
            assertThat(repo.find(pending)!!.fireAt).isEqualTo(1_000)
        }

    @Test
    fun `a double revive revives once`() =
        runBlocking<Unit> {
            val id = inState(ScheduledState.FAILED)

            assertThat(repo.revive(id, ScheduledState.FAILED, 9_000)).isTrue()
            assertThat(repo.revive(id, ScheduledState.FAILED, 9_500)).isFalse()
            assertThat(repo.find(id)!!.fireAt).isEqualTo(9_000)
        }

    @Test
    fun `discarding deletes the row and its text, only from the state named`() =
        runBlocking<Unit> {
            for (from in listOf(ScheduledState.FAILED, ScheduledState.MISSED, ScheduledState.INTERRUPTED)) {
                val id = inState(from)

                assertThat(repo.discard(id, ScheduledState.PENDING)).isFalse()
                assertThat(repo.find(id)).isNotNull()
                assertThat(repo.discard(id, from)).isTrue()
                assertThat(repo.find(id)).isNull()
                assertThat(repo.discard(id, from)).isFalse()
            }
        }

    @Test
    fun `discarding never deletes a message that is pending, in flight, or already a tombstone`() =
        runBlocking<Unit> {
            for (state in listOf(
                ScheduledState.PENDING,
                ScheduledState.SENDING,
                ScheduledState.SENT,
                ScheduledState.CANCELLED,
            )) {
                val id = inState(state)
                assertThat(repo.discard(id, state)).isFalse()
                assertThat(repo.find(id)).isNotNull()
            }
        }

    @Test
    fun `purging drops final rows older than the cutoff and nothing else`() =
        runBlocking<Unit> {
            val oldSent = add(createdAt = 10).also { repo.transition(it, ScheduledState.PENDING, ScheduledState.SENT) }
            val oldCancelled =
                add(
                    createdAt = 10,
                ).also { repo.transition(it, ScheduledState.PENDING, ScheduledState.CANCELLED) }
            val oldFailed =
                add(createdAt = 10).also {
                    repo.claim(it, 1)
                    repo.transition(it, ScheduledState.SENDING, ScheduledState.FAILED)
                }
            val oldMissed =
                add(
                    createdAt = 10,
                ).also { repo.transition(it, ScheduledState.PENDING, ScheduledState.MISSED) }
            val atCutoff =
                add(
                    createdAt = 100,
                ).also { repo.transition(it, ScheduledState.PENDING, ScheduledState.SENT) }
            val oldInterrupted =
                add(createdAt = 10).also { repo.transition(it, ScheduledState.PENDING, ScheduledState.INTERRUPTED) }
            val oldPending = add(createdAt = 10)
            val oldSending = add(createdAt = 10).also { repo.claim(it, 1) }

            val dropped = repo.purgeFinalBefore(100)

            assertThat(dropped).isEqualTo(5)
            for (gone in listOf(oldSent, oldCancelled, oldFailed, oldMissed, oldInterrupted)) {
                assertThat(repo.find(gone)).isNull()
            }
            for (kept in listOf(atCutoff, oldPending, oldSending)) assertThat(repo.find(kept)).isNotNull()
        }

    @Test
    fun `a state this build does not know is read as failed and is never fired`() =
        runBlocking<Unit> {
            database.openHelper.writableDatabase.execSQL(
                "INSERT INTO scheduled_message (address, body, sub_id, fire_at, state, created_at) " +
                    "VALUES ('+919876500000', 'x', 1, 5, 'SNOOZED', 1)",
            )

            assertThat(repo.find(1)!!.state).isEqualTo(ScheduledState.FAILED)
            assertThat(repo.pending()).isEmpty()
        }

    @Test
    fun `a new repository over the same database sees the message -- the table survives a restart`() =
        runBlocking<Unit> {
            val id = add(fireAt = 8_000)

            val afterRestart = RoomScheduledMessageRepository({ database }, Dispatchers.Unconfined)

            assertThat(afterRestart.pending().map { it.id }).containsExactly(id)
        }

    @Test
    fun `a database that cannot be read is an error, for the caller to decide`() =
        runBlocking<Unit> {
            val broken = RoomScheduledMessageRepository({ error("not opened") }, Dispatchers.Unconfined)

            assertThat(runCatching { broken.find(1) }.isFailure).isTrue()
            assertThat(runCatching { broken.pending() }.isFailure).isTrue()
            assertThat(runCatching { broken.claim(1, 1) }.isFailure).isTrue()
        }
}
