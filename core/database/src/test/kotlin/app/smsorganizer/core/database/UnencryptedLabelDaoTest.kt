package app.smsorganizer.core.database

import android.content.Context
import android.database.Cursor
import androidx.test.core.app.ApplicationProvider
import app.smsorganizer.core.model.Category
import app.smsorganizer.core.model.Classification
import app.smsorganizer.core.model.MessageKind
import app.smsorganizer.core.model.MessageLabel
import app.smsorganizer.core.model.MessageRef
import app.smsorganizer.core.model.Reason
import app.smsorganizer.core.model.SenderBlockKey
import app.smsorganizer.core.model.SenderBlockKind
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * TC-DB-01, on **UNENCRYPTED** Room.
 *
 * Robolectric cannot load SQLCipher's native library, so this runs on Android's
 * own SQLite, built by the same [buildAppDatabase] the app uses. **A green run
 * here says the schema, the DAOs and the mapping are right. It says nothing
 * about encryption**: that the file is unreadable without the key is docs/07
 * §7.2, row 2.1-b, and only a device answers it.
 */
@RunWith(RobolectricTestRunner::class)
class UnencryptedLabelDaoTest {
    private lateinit var database: AppDatabase

    @Before
    fun open() {
        database =
            buildAppDatabase(
                ApplicationProvider.getApplicationContext<Context>(),
                name = "test.db",
                openHelperFactory = null,
            )
    }

    @After
    fun close() = database.close()

    @Test
    fun `a label is stored with every field`() =
        runBlocking<Unit> {
            database.messageLabels().upsert(
                label(
                    message = MessageRef(42, MessageKind.MMS),
                    thread = 7,
                    sender = SenderBlockKey(SenderBlockKind.BRAND, "HDFCBK"),
                    classification = Classification(Category.TRANSACTIONAL, Reason.DLT_SUFFIX, 0.75f, otp = "556677"),
                    version = 3,
                    at = 1_700_000_000_000,
                ).toEntity(),
            )

            assertThat(labelRows()).containsExactly(
                listOf(
                    "MMS",
                    "42",
                    "7",
                    "BRAND",
                    "HDFCBK",
                    "TRANSACTIONAL",
                    "DLT_SUFFIX",
                    "0.75",
                    "556677",
                    "3",
                    "1700000000000",
                ),
            )
        }

    @Test
    fun `a number sender is stored as a number, and a different reason and category as themselves`() =
        runBlocking<Unit> {
            database.messageLabels().upsert(
                label(
                    sender = SenderBlockKey(SenderBlockKind.NUMBER, "9876543210"),
                    classification = Classification(Category.PROMOTIONAL, Reason.PHONE_NUMBER, 1f),
                ).toEntity(),
            )

            val row = labelRows().single()
            assertThat(row.slice(3..6)).containsExactly("NUMBER", "9876543210", "PROMOTIONAL", "PHONE_NUMBER").inOrder()
        }

    @Test
    fun `a label with no otp stores null and not a string`() =
        runBlocking<Unit> {
            database.messageLabels().upsert(label().toEntity())

            assertThat(labelRows().single()[OTP_COLUMN]).isNull()
        }

    @Test
    fun `saving a message again replaces its label`() =
        runBlocking<Unit> {
            val dao = database.messageLabels()
            dao.upsert(label(classification = Classification(Category.PERSONAL, Reason.DEFAULT, 0f)).toEntity())
            dao.upsert(
                label(
                    classification = Classification(Category.PROMOTIONAL, Reason.CONTENT, 0.9f),
                    version = 2,
                ).toEntity(),
            )

            val rows = labelRows()
            assertThat(rows).hasSize(1)
            assertThat(rows.single()[CATEGORY_COLUMN]).isEqualTo("PROMOTIONAL")
        }

    @Test
    fun `an sms and an mms with the same id are two labels`() =
        runBlocking<Unit> {
            val dao = database.messageLabels()
            dao.upsert(label(message = MessageRef(5, MessageKind.SMS)).toEntity())
            dao.upsert(label(message = MessageRef(5, MessageKind.MMS)).toEntity())

            assertThat(labelRows().map { it[0] }).containsExactly("SMS", "MMS")
        }

    @Test
    fun `no profile means no override`() =
        runBlocking<Unit> {
            assertThat(overrideOf(SenderBlockKind.BRAND, "HDFCBK")).isNull()
        }

    @Test
    fun `a stored override is read back`() =
        runBlocking<Unit> {
            profile(SenderBlockKind.BRAND, "HDFCBK", "PROMOTIONAL")

            assertThat(overrideOf(SenderBlockKind.BRAND, "HDFCBK")).isEqualTo("PROMOTIONAL")
        }

    @Test
    fun `a profile with no override is no override`() =
        runBlocking<Unit> {
            profile(SenderBlockKind.BRAND, "HDFCBK", null)

            assertThat(overrideOf(SenderBlockKind.BRAND, "HDFCBK")).isNull()
        }

    @Test
    fun `an override is keyed on kind and not on the name alone`() =
        runBlocking<Unit> {
            profile(SenderBlockKind.NUMBER, "56767", "PROMOTIONAL")

            assertThat(overrideOf(SenderBlockKind.BRAND, "56767")).isNull()
            assertThat(overrideOf(SenderBlockKind.NUMBER, "56767")).isEqualTo("PROMOTIONAL")
        }

    @Test
    fun `blocking a sender makes it blocked, and only that kind and key`() =
        runBlocking<Unit> {
            val dao = database.senderProfiles()

            dao.block("NUMBER", "56767", now = 5)

            assertThat(dao.isBlocked("NUMBER", "56767")).isTrue()
            assertThat(dao.isBlocked("BRAND", "56767")).isFalse()
            assertThat(dao.isBlocked("NUMBER", "56768")).isFalse()
        }

    @Test
    fun `blocking a sender keeps the override the user gave it`() =
        runBlocking<Unit> {
            profile(SenderBlockKind.BRAND, "HDFCBK", "PROMOTIONAL")

            database.senderProfiles().block("BRAND", "HDFCBK", now = 9)

            assertThat(overrideOf(SenderBlockKind.BRAND, "HDFCBK")).isEqualTo("PROMOTIONAL")
            assertThat(database.senderProfiles().isBlocked("BRAND", "HDFCBK")).isTrue()
        }

    @Test
    fun `unblocking clears the block and keeps the override, and makes no row for a stranger`() =
        runBlocking<Unit> {
            val dao = database.senderProfiles()
            profile(SenderBlockKind.BRAND, "HDFCBK", "PROMOTIONAL")
            dao.block("BRAND", "HDFCBK", now = 1)

            dao.unblock("BRAND", "HDFCBK", now = 2)
            dao.unblock("BRAND", "NOBODY", now = 2)

            assertThat(dao.isBlocked("BRAND", "HDFCBK")).isFalse()
            assertThat(overrideOf(SenderBlockKind.BRAND, "HDFCBK")).isEqualTo("PROMOTIONAL")
            assertThat(profileCount()).isEqualTo(1)
        }

    @Test
    fun `a block and its timestamp are written together`() =
        runBlocking<Unit> {
            database.senderProfiles().block("BRAND", "HDFCBK", now = 1234)

            val cursor =
                database.openHelper.readableDatabase.query(
                    "SELECT blocked, muted, updated_at FROM sender_profile",
                )
            cursor.use {
                it.moveToFirst()
                // muted has no writer: a block must not set it.
                assertThat(listOf(it.getInt(0), it.getInt(1), it.getLong(2))).containsExactly(1, 0, 1234L).inOrder()
            }
        }

    @Test
    fun `a category name nothing answers to reads as no override`() {
        assertThat(categoryOrNull("SOMETHING_NEWER")).isNull()
        assertThat(categoryOrNull(null)).isNull()
        assertThat(categoryOrNull("TRANSACTIONAL")).isEqualTo(Category.TRANSACTIONAL)
    }

    private suspend fun overrideOf(
        kind: SenderBlockKind,
        key: String,
    ): String? = database.senderProfiles().overrideCategory(kind.name, key)

    private fun profileCount(): Int =
        database.openHelper.readableDatabase.query("SELECT COUNT(*) FROM sender_profile").use {
            it.moveToFirst()
            it.getInt(0)
        }

    private fun profile(
        kind: SenderBlockKind,
        key: String,
        category: String?,
    ) {
        database.openHelper.writableDatabase.execSQL(
            "INSERT INTO sender_profile (sender_kind, sender_key, override_category, updated_at) VALUES (?, ?, ?, 0)",
            arrayOf<Any?>(kind.name, key, category),
        )
    }

    /** Every column of every row, as text (null stays null), in the table's own order. */
    private fun labelRows(): List<List<String?>> =
        database.openHelper.readableDatabase
            .query(
                "SELECT kind, provider_id, thread_id, sender_kind, sender_key, category, reason, confidence, otp, " +
                    "classifier_version, classified_at FROM message_label ORDER BY rowid",
            ).use { cursor -> cursor.rows() }

    private fun Cursor.rows(): List<List<String?>> {
        val out = mutableListOf<List<String?>>()
        while (moveToNext()) out += (0 until columnCount).map { if (isNull(it)) null else getString(it) }
        return out
    }

    // Every field of a label, each with a default, so a test names only the ones it is about.
    @Suppress("LongParameterList")
    private fun label(
        message: MessageRef = MessageRef(1, MessageKind.SMS),
        thread: Long = 1,
        sender: SenderBlockKey = SenderBlockKey(SenderBlockKind.BRAND, "HDFCBK"),
        classification: Classification = Classification(Category.PERSONAL, Reason.DEFAULT, 0.5f),
        version: Int = 1,
        at: Long = 0,
    ) = MessageLabel(message, thread, sender, classification, version, at)

    private companion object {
        const val OTP_COLUMN = 8
        const val CATEGORY_COLUMN = 5
    }
}
