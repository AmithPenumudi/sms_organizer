package app.smsorganizer.core.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.cash.turbine.test
import app.smsorganizer.core.database.AppDatabase
import app.smsorganizer.core.database.buildAppDatabase
import app.smsorganizer.core.model.SenderBlockKey
import app.smsorganizer.core.model.SenderBlockKind
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.coroutines.CoroutineContext

/**
 * [RoomBlockedSenderRepository] on **UNENCRYPTED** Room (docs/07 §3.10): the
 * same [buildAppDatabase] the app uses, Android's own SQLite underneath. Green
 * here is "a block is stored and read back correctly", never "the encrypted
 * database works".
 *
 * The test that matters is `a block survives the process`: it asks a **second**
 * repository over a **second** database opened on the same file. A test that
 * blocked and asked through one instance would pass for an in-memory set too.
 */
@RunWith(RobolectricTestRunner::class)
class RoomBlockedSenderRepositoryUnencryptedTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val opened = mutableListOf<AppDatabase>()
    private val failures = mutableListOf<Pair<String, Throwable>>()
    private val hdfc = SenderBlockKey(SenderBlockKind.BRAND, "HDFCBK")
    private val shortCode = SenderBlockKey(SenderBlockKind.NUMBER, "56767")

    @After
    fun close() = opened.forEach { it.close() }

    private fun open(name: String = "test.db"): AppDatabase =
        buildAppDatabase(context, name, null).also { opened += it }

    private fun repository(
        database: AppDatabase,
        clock: () -> Long = { 0L },
    ) = RoomBlockedSenderRepository({ database }, Dispatchers.Unconfined, clock) { stage, failure ->
        failures +=
            stage to failure
    }

    @Test
    fun `a sender nobody blocked is not blocked`() =
        runBlocking<Unit> {
            val repository = repository(open())

            assertThat(repository.isBlocked(hdfc)).isFalse()
            assertThat(repository.observeBlocked().first()).isEmpty()
        }

    @Test
    fun `a block survives the process`() =
        runBlocking<Unit> {
            val first = open("blocks.db")
            repository(first).block(hdfc)
            first.close()

            // A new database object over the same file, and a new repository over
            // that: what a restarted process has.
            val restarted = repository(open("blocks.db"))

            assertThat(restarted.isBlocked(hdfc)).isTrue()
            assertThat(restarted.observeBlocked().first()).containsExactly(hdfc)
        }

    @Test
    fun `a block is for that kind and that key, not the name`() =
        runBlocking<Unit> {
            val repository = repository(open())
            repository.block(shortCode)

            assertThat(repository.isBlocked(shortCode)).isTrue()
            assertThat(repository.isBlocked(SenderBlockKey(SenderBlockKind.BRAND, "56767"))).isFalse()
        }

    @Test
    fun `blocking again changes nothing and unblocking a stranger changes nothing`() =
        runBlocking<Unit> {
            val repository = repository(open())
            repository.block(hdfc)
            repository.block(hdfc)
            repository.unblock(shortCode)

            assertThat(repository.observeBlocked().first()).containsExactly(hdfc)
        }

    @Test
    fun `an unblocked sender is no longer blocked and the others still are`() =
        runBlocking<Unit> {
            val repository = repository(open())
            repository.block(hdfc)
            repository.block(shortCode)

            repository.unblock(hdfc)

            assertThat(repository.isBlocked(hdfc)).isFalse()
            assertThat(repository.observeBlocked().first()).containsExactly(shortCode)
        }

    @Test
    fun `the set is re-emitted when it changes`() =
        runBlocking<Unit> {
            val repository = repository(open())

            repository.observeBlocked().test {
                assertThat(awaitItem()).isEmpty()
                repository.block(hdfc)
                assertThat(awaitItem()).containsExactly(hdfc)
                repository.unblock(hdfc)
                assertThat(awaitItem()).isEmpty()
            }
        }

    @Test
    fun `the time of a block comes from the clock`() =
        runBlocking<Unit> {
            val database = open()
            repository(database) { 4321L }.block(hdfc)

            database.openHelper.readableDatabase.query("SELECT updated_at FROM sender_profile").use {
                it.moveToFirst()
                assertThat(it.getLong(0)).isEqualTo(4321L)
            }
        }

    @Test
    fun `a set that cannot be read is observed as empty and reported`() =
        runBlocking<Unit> {
            val broken =
                RoomBlockedSenderRepository(
                    { error("keystore unavailable") },
                    Dispatchers.Unconfined,
                    { 0L },
                ) { stage, failure ->
                    failures += stage to failure
                }

            assertThat(broken.observeBlocked().first()).isEmpty()
            assertThat(failures.map { it.first }).containsExactly("observeBlocked")
        }

    @Test
    fun `a lookup that cannot be answered throws and does not guess`() {
        val broken =
            RoomBlockedSenderRepository({ error("keystore unavailable") }, Dispatchers.Unconfined, { 0L }) { _, _ -> }

        val thrown = runCatching { runBlocking { broken.isBlocked(hdfc) } }

        assertThat(thrown.exceptionOrNull()).hasMessageThat().isEqualTo("keystore unavailable")
    }

    private fun recording(dispatched: MutableList<String>) =
        object : CoroutineDispatcher() {
            override fun dispatch(
                context: CoroutineContext,
                block: Runnable,
            ) {
                dispatched += "dispatch"
                block.run()
            }
        }

    @Test
    fun `asking runs on the dispatcher it was given`() =
        runBlocking<Unit> {
            val dispatched = mutableListOf<String>()
            RoomBlockedSenderRepository({ open() }, recording(dispatched), { 0L }) { _, _ -> }.isBlocked(hdfc)
            assertThat(dispatched).isNotEmpty()
        }

    @Test
    fun `blocking runs on the dispatcher it was given`() =
        runBlocking<Unit> {
            val dispatched = mutableListOf<String>()
            RoomBlockedSenderRepository({ open() }, recording(dispatched), { 0L }) { _, _ -> }.block(hdfc)
            assertThat(dispatched).isNotEmpty()
        }

    @Test
    fun `unblocking runs on the dispatcher it was given`() =
        runBlocking<Unit> {
            val dispatched = mutableListOf<String>()
            RoomBlockedSenderRepository({ open() }, recording(dispatched), { 0L }) { _, _ -> }.unblock(hdfc)
            assertThat(dispatched).isNotEmpty()
        }
}
