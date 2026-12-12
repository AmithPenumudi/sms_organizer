package app.smsorganizer.core.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.smsorganizer.core.database.AppDatabase
import app.smsorganizer.core.database.DATABASE_NAME
import app.smsorganizer.core.database.buildAppDatabase
import app.smsorganizer.core.domain.ScanInbox
import app.smsorganizer.core.model.Category
import app.smsorganizer.core.model.Classification
import app.smsorganizer.core.model.Reason
import app.smsorganizer.core.model.ScanState
import app.smsorganizer.core.testing.FakeContactRepository
import app.smsorganizer.core.testing.FakeMessageRepository
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * [RoomScanStateRepository] on **UNENCRYPTED** Room (docs/07 §3.10), and the
 * enqueue rule of ADR-0016 over it: a scan is needed whenever the database holds
 * no completed scan -- so a database recreated on a *later* launch needs one
 * exactly as a first launch does.
 */
@RunWith(RobolectricTestRunner::class)
class RoomScanStateRepositoryUnencryptedTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val opened = mutableListOf<AppDatabase>()

    @After
    fun close() = opened.forEach { it.close() }

    private fun open(): AppDatabase = buildAppDatabase(context, DATABASE_NAME, null).also { opened += it }

    private fun repository(database: AppDatabase) = RoomScanStateRepository({ database }, Dispatchers.Unconfined)

    private fun scanOver(database: AppDatabase) =
        ScanInbox(
            messages = FakeMessageRepository(),
            contacts = FakeContactRepository(),
            classify = { Classification(Category.PERSONAL, Reason.DEFAULT, 1f) },
            labels = RoomLabelRepository({ database }, Dispatchers.Unconfined) { _, _ -> },
            scanState = repository(database),
            now = { 0L },
            reportFailure = { _, _ -> },
        )

    @Test
    fun `nothing is stored until a scan state is saved, then the last one saved comes back`() =
        runBlocking<Unit> {
            val repository = repository(open())
            assertThat(repository.state()).isNull()

            repository.save(ScanState(lastSmsId = 5, lastMmsId = 2, classifierVersion = 1, completedAt = null))
            repository.save(ScanState(lastSmsId = 9, lastMmsId = 4, classifierVersion = 1, completedAt = 77))

            assertThat(repository.state()).isEqualTo(ScanState(9, 4, 1, 77))
        }

    @Test
    fun `a scan state survives the process`() =
        runBlocking<Unit> {
            val first = open()
            repository(first).save(ScanState(9, 4, 1, 77))
            first.close()

            assertThat(repository(open()).state()).isEqualTo(ScanState(9, 4, 1, 77))
        }

    @Test
    fun `a completed scan is not needed again, until the database is recreated on a later launch`() =
        runBlocking<Unit> {
            val first = open()
            // An inbox with nothing in it still completes, and records that it did.
            scanOver(first)()
            assertThat(scanOver(first).isNeeded()).isFalse()
            first.close()

            // The key was lost: the old file is discarded and an empty one made.
            check(context.deleteDatabase(DATABASE_NAME))
            val recreated = open()

            assertThat(scanOver(recreated).isNeeded()).isTrue()
        }
}
