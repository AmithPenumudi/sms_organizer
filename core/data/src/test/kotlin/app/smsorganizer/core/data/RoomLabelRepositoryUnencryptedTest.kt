package app.smsorganizer.core.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.cash.turbine.test
import app.smsorganizer.core.database.AppDatabase
import app.smsorganizer.core.database.buildAppDatabase
import app.smsorganizer.core.model.Category
import app.smsorganizer.core.model.Classification
import app.smsorganizer.core.model.LabelWrite
import app.smsorganizer.core.model.MessageKind
import app.smsorganizer.core.model.MessageLabel
import app.smsorganizer.core.model.MessageRef
import app.smsorganizer.core.model.Reason
import app.smsorganizer.core.model.SenderBlockKey
import app.smsorganizer.core.model.SenderBlockKind
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import kotlin.coroutines.CoroutineContext

/**
 * [RoomLabelRepository] on **UNENCRYPTED** Room: Robolectric cannot load
 * SQLCipher's native library (docs/07 §3.10), so this goes through the same
 * [buildAppDatabase] the app uses with Android's own SQLite. Green here is
 * "the repository maps and stores correctly", never "the encrypted database
 * works" (docs/07 §7.2, rows 2.1-b and 2.1-c).
 */
@RunWith(RobolectricTestRunner::class)
class RoomLabelRepositoryUnencryptedTest {
    private lateinit var database: AppDatabase
    private lateinit var repository: RoomLabelRepository

    @Before
    fun open() {
        database =
            buildAppDatabase(
                ApplicationProvider.getApplicationContext<Context>(),
                name = "test.db",
                openHelperFactory = null,
            )
        repository = RoomLabelRepository({ database }, Dispatchers.Unconfined) { _, _ -> }
    }

    @After
    fun close() = database.close()

    @Test
    fun `a saved label is stored under its message, thread and sender`() =
        runBlocking<Unit> {
            repository.save(
                MessageLabel(
                    message = MessageRef(9, MessageKind.MMS),
                    threadId = 4,
                    sender = SenderBlockKey(SenderBlockKind.NUMBER, "9876543210"),
                    classification = Classification(Category.TRANSACTIONAL, Reason.CONTENT, 0.5f, otp = "1234"),
                    classifierVersion = 2,
                    classifiedAt = 77,
                ),
                messageDate = 5,
            )

            assertThat(rows())
                .containsExactly(
                    listOf("MMS", "9", "4", "NUMBER", "9876543210", "TRANSACTIONAL", "CONTENT", "1234", "2", "77"),
                )
        }

    @Test
    fun `the classification of a stored message is read back, and of one never stored is null`() =
        runBlocking<Unit> {
            val message = MessageRef(9, MessageKind.MMS)
            repository.save(
                MessageLabel(
                    message = message,
                    threadId = 4,
                    sender = SenderBlockKey(SenderBlockKind.NUMBER, "9876543210"),
                    classification = Classification(Category.PROMOTIONAL, Reason.DLT_SUFFIX, 0.7f),
                    classifierVersion = 2,
                    classifiedAt = 77,
                ),
                messageDate = 5,
            )

            assertThat(repository.classificationOf(message))
                .isEqualTo(Classification(Category.PROMOTIONAL, Reason.DLT_SUFFIX, 0.7f))
            assertThat(repository.classificationOf(MessageRef(10, MessageKind.MMS))).isNull()
            // The same id in the other table is another message (ADR-0010's key).
            assertThat(repository.classificationOf(MessageRef(9, MessageKind.SMS))).isNull()
        }

    // ---- the OTP chip's codes (FR-S4, step 2.3a) ----

    private suspend fun saveWithCode(
        id: Long,
        kind: MessageKind,
        thread: Long,
        code: String?,
        reason: Reason = Reason.CONTENT,
    ) = repository.save(
        MessageLabel(
            message = MessageRef(id, kind),
            threadId = thread,
            sender = SenderBlockKey(SenderBlockKind.BRAND, "HDFCBK"),
            classification = Classification(Category.TRANSACTIONAL, reason, 0.9f, otp = code),
            classifierVersion = 1,
            classifiedAt = 0,
        ),
        messageDate = 5,
    )

    @Test
    fun `a thread's codes are the labels that hold one, by message and table`() =
        runBlocking<Unit> {
            saveWithCode(1, MessageKind.SMS, thread = 7, code = "483921")
            saveWithCode(1, MessageKind.MMS, thread = 7, code = "111222")
            saveWithCode(2, MessageKind.SMS, thread = 7, code = null)
            saveWithCode(3, MessageKind.SMS, thread = 8, code = "999999")

            val codes = repository.observeOtps(7).first()

            assertThat(codes)
                .containsExactly(MessageRef(1, MessageKind.SMS), "483921", MessageRef(1, MessageKind.MMS), "111222")
        }

    @Test
    fun `a code recorded while the thread is observed arrives`() =
        runBlocking<Unit> {
            repository.observeOtps(7).test {
                assertThat(awaitItem()).isEmpty()

                saveWithCode(1, MessageKind.SMS, thread = 7, code = "483921")

                assertThat(awaitItem()).containsExactly(MessageRef(1, MessageKind.SMS), "483921")
                cancelAndIgnoreRemainingEvents()
            }
        }

    /** The user moved the sender: the label's reason changes, the code in the message does not. */
    @Test
    fun `a move does not take the code off the chip`() =
        runBlocking<Unit> {
            saveWithCode(1, MessageKind.SMS, thread = 7, code = "483921")

            repository.moveSender(SenderBlockKey(SenderBlockKind.BRAND, "HDFCBK"), Category.PROMOTIONAL, now = 9)

            assertThat(repository.observeOtps(7).first()).containsExactly(MessageRef(1, MessageKind.SMS), "483921")
        }

    @Test
    fun `saving a message twice keeps the second verdict`() =
        runBlocking<Unit> {
            val ref = MessageRef(1, MessageKind.SMS)
            repository.save(label(ref, Category.PERSONAL), messageDate = 1)
            repository.save(label(ref, Category.PROMOTIONAL), messageDate = 2)

            assertThat(rows().map { it[5] }).containsExactly("PROMOTIONAL")
        }

    @Test
    fun `a sender with no override has none`() =
        runBlocking<Unit> {
            assertThat(repository.senderOverride(SenderBlockKey(SenderBlockKind.BRAND, "HDFCBK"))).isNull()
        }

    @Test
    fun `a stored override is the category for that sender`() =
        runBlocking<Unit> {
            profile("BRAND", "HDFCBK", "PROMOTIONAL")

            assertThat(repository.senderOverride(SenderBlockKey(SenderBlockKind.BRAND, "HDFCBK")))
                .isEqualTo(Category.PROMOTIONAL)
        }

    @Test
    fun `an override on a number does not move a brand with those digits`() =
        runBlocking<Unit> {
            profile("NUMBER", "56767", "PROMOTIONAL")

            assertThat(repository.senderOverride(SenderBlockKey(SenderBlockKind.BRAND, "56767"))).isNull()
            assertThat(repository.senderOverride(SenderBlockKey(SenderBlockKind.NUMBER, "56767")))
                .isEqualTo(Category.PROMOTIONAL)
        }

    @Test
    fun `the database is not opened until a label is wanted`() {
        var opened = 0

        RoomLabelRepository({
            opened++
            database
        }, Dispatchers.Unconfined) { _, _ -> }

        assertThat(opened).isEqualTo(0)
    }

    @Test
    fun `a database that cannot be opened fails the call and not the construction`() {
        val repository = RoomLabelRepository({ error("keystore unavailable") }, Dispatchers.Unconfined) { _, _ -> }

        val thrown =
            runCatching { runBlocking { repository.senderOverride(SenderBlockKey(SenderBlockKind.BRAND, "X")) } }

        assertThat(thrown.exceptionOrNull()).hasMessageThat().isEqualTo("keystore unavailable")
    }

    @Test
    fun `a batch is stored whole and moves the conversation's category`() =
        runBlocking<Unit> {
            repository.saveAll(
                listOf(
                    LabelWrite(label(MessageRef(1, MessageKind.SMS), Category.PERSONAL), messageDate = 10),
                    LabelWrite(label(MessageRef(2, MessageKind.SMS), Category.PROMOTIONAL), messageDate = 20),
                ),
            )

            assertThat(rows().map { it[5] }).containsExactly("PERSONAL", "PROMOTIONAL")
            database.openHelper.readableDatabase
                .query(
                    "SELECT category, category_at FROM conversation_meta WHERE thread_id = 1",
                ).use {
                    it.moveToFirst()
                    assertThat(it.getString(0) to it.getLong(1)).isEqualTo("PROMOTIONAL" to 20L)
                }
        }

    @Test
    fun `a verdict does not replace the user's own`() =
        runBlocking<Unit> {
            val ref = MessageRef(1, MessageKind.SMS)
            repository.save(label(ref, Category.PROMOTIONAL, Reason.USER_OVERRIDE), messageDate = 1)

            repository.save(label(ref, Category.TRANSACTIONAL), messageDate = 2)

            assertThat(rows().map { it[5] }).containsExactly("PROMOTIONAL")
        }

    @Test
    fun `the conversation categories are what the labels cached, re-emitted as scans land`() =
        runBlocking<Unit> {
            repository.observeConversationCategories().test {
                assertThat(awaitItem()).isEmpty()

                repository.save(label(MessageRef(1, MessageKind.SMS), Category.TRANSACTIONAL), messageDate = 10)
                assertThat(awaitItem()).containsExactly(1L, Category.TRANSACTIONAL)

                repository.save(label(MessageRef(2, MessageKind.SMS), Category.PROMOTIONAL), messageDate = 20)
                assertThat(awaitItem()).containsExactly(1L, Category.PROMOTIONAL)
                cancelAndIgnoreRemainingEvents()
            }
        }

    /**
     * Step 2.5's pins and mutes write `conversation_meta` rows that have **no
     * category**. Reading them as one would break the tabs for every
     * conversation, not just theirs.
     */
    @Test
    fun `a conversation row with no category is not a category and does not hide the others`() =
        runBlocking<Unit> {
            repository.save(label(MessageRef(1, MessageKind.SMS), Category.PROMOTIONAL), messageDate = 10)
            database.openHelper.writableDatabase.execSQL(
                "INSERT INTO conversation_meta (thread_id, pinned) VALUES (99, 1)",
            )

            assertThat(repository.observeConversationCategories().first()).containsExactly(1L, Category.PROMOTIONAL)
        }

    @Test
    fun `the sender overrides observed are the ones stored, by kind and key`() =
        runBlocking<Unit> {
            profile("BRAND", "HDFCBK", "PROMOTIONAL")
            profile("NUMBER", "56767", "TRANSACTIONAL")
            profile("BRAND", "NOBODY", null)

            repository.observeSenderOverrides().test {
                assertThat(awaitItem())
                    .containsExactly(
                        SenderBlockKey(SenderBlockKind.BRAND, "HDFCBK"),
                        Category.PROMOTIONAL,
                        SenderBlockKey(SenderBlockKind.NUMBER, "56767"),
                        Category.TRANSACTIONAL,
                    )
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `a database that cannot be read draws nothing labelled, and says so`() =
        runBlocking<Unit> {
            val failures = mutableListOf<String>()
            val broken =
                RoomLabelRepository({ error("keystore unavailable") }, Dispatchers.Unconfined) { stage, _ ->
                    failures +=
                        stage
                }

            assertThat(broken.observeConversationCategories().first()).isEmpty()
            assertThat(broken.observeSenderOverrides().first()).isEmpty()
            assertThat(failures).containsExactly("observeConversationCategories", "observeSenderOverrides").inOrder()
        }

    // ---- auto-clean's batched read (FR-S8, step 2.3c) ----

    @Test
    fun `classifications are read by message and table, in batches past SQLite's variable limit`() =
        runBlocking<Unit> {
            for (id in 1L..1_100L) {
                saveWithCode(
                    id,
                    MessageKind.SMS,
                    thread = 7,
                    code = null,
                    reason = Reason.DLT_SUFFIX,
                )
            }
            saveWithCode(5, MessageKind.MMS, thread = 7, code = "483921")

            val wanted =
                (1L..1_100L).map { MessageRef(it, MessageKind.SMS) } +
                    MessageRef(5, MessageKind.MMS) +
                    MessageRef(9_999, MessageKind.SMS)
            val found = repository.classificationsOf(wanted)

            assertThat(found).hasSize(1_101)
            assertThat(found[MessageRef(5, MessageKind.MMS)]?.otp).isEqualTo("483921")
            assertThat(found[MessageRef(5, MessageKind.SMS)]?.otp).isNull()
            assertThat(found).doesNotContainKey(MessageRef(9_999, MessageKind.SMS))
        }

    // ---- when each label was written (step 2.31: the catch-up's staleness test) ----

    @Test
    fun `the time a label was written is read by message and table, and a message with no label is absent`() =
        runBlocking<Unit> {
            saveAt(5, MessageKind.SMS, classifiedAt = 1_111)
            saveAt(5, MessageKind.MMS, classifiedAt = 2_222)

            val found =
                repository.classifiedAtOf(
                    listOf(
                        MessageRef(5, MessageKind.SMS),
                        MessageRef(5, MessageKind.MMS),
                        MessageRef(6, MessageKind.SMS),
                    ),
                )

            assertThat(found)
                .containsExactly(MessageRef(5, MessageKind.SMS), 1_111L, MessageRef(5, MessageKind.MMS), 2_222L)
        }

    /** The ids go to SQLite in batches: a scan's window is one page, but the variable limit is per statement. */
    @Test
    fun `the time a label was written is read for more refs than one statement takes`() =
        runBlocking<Unit> {
            saveAt(1, MessageKind.SMS, classifiedAt = 7)

            val found = repository.classifiedAtOf((1L..40_000L).map { MessageRef(it, MessageKind.SMS) })

            assertThat(found).containsExactly(MessageRef(1, MessageKind.SMS), 7L)
        }

    @Test
    fun `asking when no messages were labelled asks nothing`() =
        runBlocking<Unit> {
            assertThat(repository.classifiedAtOf(emptyList())).isEmpty()
        }

    private suspend fun saveAt(
        id: Long,
        kind: MessageKind,
        classifiedAt: Long,
    ) = repository.save(
        MessageLabel(
            message = MessageRef(id, kind),
            threadId = 7,
            sender = SenderBlockKey(SenderBlockKind.BRAND, "HDFCBK"),
            classification = Classification(Category.TRANSACTIONAL, Reason.CONTENT, 0.9f),
            classifierVersion = 1,
            classifiedAt = classifiedAt,
        ),
        messageDate = 5,
    )

    /** The variable limit is per statement: this many refs must be split, not sent at once. */
    @Test
    fun `a read of more refs than SQLite takes variables in one statement still goes through`() =
        runBlocking<Unit> {
            saveWithCode(1, MessageKind.SMS, thread = 7, code = "483921")

            val found = repository.classificationsOf((1L..40_000L).map { MessageRef(it, MessageKind.SMS) })

            assertThat(found.keys).containsExactly(MessageRef(1, MessageKind.SMS))
        }

    @Test
    fun `asking about no messages asks nothing`() =
        runBlocking<Unit> {
            assertThat(repository.classificationsOf(emptyList())).isEmpty()
        }

    /** FR-S4: a store that cannot be read draws no chips, and the conversation still draws (NFR-3). */
    @Test
    fun `a database that cannot be read draws no chips, and says so`() =
        runBlocking<Unit> {
            val failures = mutableListOf<String>()
            val broken =
                RoomLabelRepository({ error("keystore unavailable") }, Dispatchers.Unconfined) { stage, _ ->
                    failures +=
                        stage
                }

            assertThat(broken.observeOtps(7).first()).isEmpty()
            assertThat(failures).containsExactly("observeOtps")
        }

    private fun recordingDispatcher(dispatched: MutableList<String>) =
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
    fun `saving runs on the dispatcher it was given`() =
        runBlocking<Unit> {
            val dispatched = mutableListOf<String>()

            RoomLabelRepository({ database }, recordingDispatcher(dispatched)) { _, _ -> }
                .save(label(MessageRef(1, MessageKind.SMS), Category.PERSONAL), messageDate = 1)

            assertThat(dispatched).isNotEmpty()
        }

    @Test
    fun `reading an override runs on the dispatcher it was given`() =
        runBlocking<Unit> {
            val dispatched = mutableListOf<String>()

            RoomLabelRepository({ database }, recordingDispatcher(dispatched)) { _, _ -> }
                .senderOverride(SenderBlockKey(SenderBlockKind.BRAND, "X"))

            assertThat(dispatched).isNotEmpty()
        }

    private fun label(
        ref: MessageRef,
        category: Category,
        reason: Reason = Reason.DEFAULT,
    ) = MessageLabel(
        message = ref,
        threadId = 1,
        sender = SenderBlockKey(SenderBlockKind.BRAND, "HDFCBK"),
        classification = Classification(category, reason, 1f),
        classifierVersion = 1,
        classifiedAt = 0,
    )

    private fun profile(
        kind: String,
        key: String,
        category: String?,
    ) = database.openHelper.writableDatabase.execSQL(
        "INSERT INTO sender_profile (sender_kind, sender_key, override_category, updated_at) VALUES (?, ?, ?, 0)",
        arrayOf<Any?>(kind, key, category),
    )

    private fun rows(): List<List<String?>> =
        database.openHelper.readableDatabase
            .query(
                "SELECT kind, provider_id, thread_id, sender_kind, sender_key, category, reason, otp, " +
                    "classifier_version, classified_at FROM message_label ORDER BY rowid",
            ).use { cursor ->
                buildList {
                    while (cursor.moveToNext()) add((0 until cursor.columnCount).map { cursor.getString(it) })
                }
            }
}
