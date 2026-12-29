package app.smsorganizer.perf

import android.content.ContentProvider
import android.content.ContentProviderOperation
import android.content.ContentResolver
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.ContextWrapper
import android.database.Cursor
import android.net.Uri
import android.os.Bundle
import android.os.CancellationSignal
import android.os.SystemClock
import android.provider.Telephony
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.smsorganizer.SmsOrganizerApp
import app.smsorganizer.core.data.PhoneLookupContactRepository
import app.smsorganizer.core.data.TelephonyMessageRepository
import com.google.common.truth.Truth.assertWithMessage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CopyOnWriteArrayList

/**
 * What the inbox's first emission costs the **real Telephony provider** (TC-PERF-03, TC-PERF-04; docs/07 §3.23, §5).
 *
 * The only timing build (`benchmark`) uses in-memory repositories (ADR-0006), so nothing else in CI reads the provider
 * the way a cold open does. This test seeds a synthetic inbox of `threads` threads of `perThread` messages each, blanks
 * the provider's snippet over `blankPercent` of them (the shape TC-READ-07 was found on), and then reads it the way the
 * inbox does, twice:
 *
 * 1. **end to end**: the app's own `observeInbox` to its first emission, the real graph, encrypted database and all;
 * 2. **through a recording resolver**: the real [TelephonyMessageRepository] and [PhoneLookupContactRepository] over a
 *    resolver that records every query's URI, its selection *template* (placeholders, never values), the **rows it
 *    returned** and how long it took.
 *
 * **What this asserts, and what it only reports.** It asserts only that the measurement measured something: the seeded
 * provider holds what was asked for, the inbox came back with every thread, every blank thread was given a preview, and
 * the recorder saw the queries that must exist (and none that must not). A run that seeded nothing, or whose recorder
 * saw nothing, **fails** -- it never reports a green zero. Whether the *numbers* are acceptable is not decided here: it
 * writes `FIRSTPAINT key=value` lines and `tools/perf/first_paint_report.py` turns a set of cells into counts, growth and
 * a verdict, report-only (docs/07 §5: a check enters the gate after it has been seen red on a bad build and green on a
 * good one).
 *
 * **Counts are the measurement; milliseconds are not.** Rows returned and queries issued do not depend on the host.
 * Milliseconds here come from a software-rendered emulator: they are logged under `EMULATOR_MS` only so a growth ratio
 * can be taken, and are never a phone figure.
 *
 * All data is synthetic (CLAUDE.md). Nothing logged is a message body or an address: the log holds counts, millisecond
 * stages and SQL templates with `?` in place of every value. The role must be held and `READ_CONTACTS` granted before
 * this runs; `tools/perf/first-paint.sh` does both.
 */
@RunWith(AndroidJUnit4::class)
class InboxFirstPaintCostTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context: Context = instrumentation.targetContext
    private val args = InstrumentationRegistry.getArguments()
    private val threads = args.getString("threads")?.toInt() ?: DEFAULT_THREADS
    private val perThread = args.getString("perThread")?.toInt() ?: DEFAULT_PER_THREAD
    private val blankPercent = args.getString("blankPercent")?.toInt() ?: DEFAULT_BLANK_PERCENT
    private val expectedBlank = threads * blankPercent / PERCENT

    /**
     * `-e seed false` reads the inbox the provider already holds, **in a fresh process** (the instrumentation has just
     * started the app), and measures only the first emission. That is the one mode in which the encrypted database is opened
     * inside the measurement rather than minutes before it, by the app's own start-up: the seeded modes cannot see that cost.
     */
    private val seeding = args.getString("seed") != "false"
    private val container get() = (context.applicationContext as SmsOrganizerApp).container

    @Test
    fun firstInboxEmissionOverTheRealProvider() {
        assertWithMessage("the app must hold the SMS role (tools/perf/first-paint.sh grants it)")
            .that(container.defaultSmsApp.isDefaultSmsApp())
            .isTrue()
        val seeded: Seeded
        if (seeding) {
            say("cell", "threads=$threads perThread=$perThread blankPercent=$blankPercent")
            seeded = seed()
            // A seeding that did not produce what was asked for is a failure of the run, not a measurement of a smaller inbox.
            assertWithMessage("threads in the provider after seeding").that(seeded.threads).isEqualTo(threads)
            assertWithMessage("rows in the provider after seeding").that(seeded.rows).isEqualTo(threads * perThread)
            assertWithMessage("threads with a blank snippet (the provider must have kept the shape asked for)")
                .that(seeded.blankThreads)
                .isEqualTo(expectedBlank)
        } else {
            val held = threadRows()
            seeded = Seeded(held.size, held.sumOf { it.third }, held.count { it.second })
            assertWithMessage("threads already in the provider (a cold read needs a seeded run before it)")
                .that(seeded.threads)
                .isGreaterThan(0)
            // Labelled by what the provider holds, not by the arguments, and marked cold so the report keeps it apart.
            say(
                "cell",
                "threads=${seeded.threads} perThread=${seeded.rows / seeded.threads} " +
                    "blankPercent=${seeded.blankThreads * PERCENT / seeded.threads} cold=true",
            )
        }

        // 1. End to end, first thing in this process: whatever the app has already opened (the database, say) is warm,
        // and the line says so by being the first one measured.
        val endToEndStart = SystemClock.elapsedRealtime()
        val inbox = runBlocking { container.observeInbox().first() }
        val endToEndMs = SystemClock.elapsedRealtime() - endToEndStart
        assertWithMessage("conversations in the app's own first emission").that(inbox.size).isEqualTo(seeded.threads)
        say("EMULATOR_MS end_to_end_first_emission", endToEndMs)

        // 2. The same read through a recorder, on a repository whose preview cache is empty.
        val recorder = RecordingProvider(context.contentResolver)
        val recording = ContentResolver.wrap(recorder)
        val recordingContext =
            object : ContextWrapper(context) {
                override fun getContentResolver(): ContentResolver = recording
            }
        val repository = TelephonyMessageRepository(recordingContext, Dispatchers.IO)
        val repositoryStart = SystemClock.elapsedRealtime()
        val conversations = runBlocking { repository.observeConversations().first() }
        val repositoryMs = SystemClock.elapsedRealtime() - repositoryStart
        say("EMULATOR_MS repository_first_emission", repositoryMs)
        assertWithMessage(
            "conversations from the recording repository",
        ).that(conversations.size).isEqualTo(seeded.threads)
        assertWithMessage("conversations still without a preview after the read")
            .that(conversations.count { it.snippet.isBlank() })
            .isEqualTo(0)

        // The contacts half of building a row, as `summarise` asks it: one lookup per distinct address, cold.
        val contacts = PhoneLookupContactRepository(recording, Dispatchers.IO, permitted = { true })
        val contactsStart = SystemClock.elapsedRealtime()
        runBlocking { conversations.flatMap { it.addresses }.distinct().forEach { contacts.lookup(it) } }
        say("EMULATOR_MS contact_lookups", SystemClock.elapsedRealtime() - contactsStart)

        report(recorder.records, seeded)

        val previewQueries = recorder.records.count { it.selection.orEmpty().contains("thread_id IN (") }
        if (seeded.blankThreads > 0) {
            assertWithMessage("the recorder saw the preview queries a blank thread must cause")
                .that(previewQueries)
                .isGreaterThan(0)
        } else {
            assertWithMessage("with no blank snippet no preview query may be issued")
                .that(previewQueries)
                .isEqualTo(0)
        }
        assertWithMessage("the recorder saw the conversation list query")
            .that(recorder.records.any { it.uri.contains("conversations") })
            .isTrue()
    }

    // ---- what is written ------------------------------------------------------------------------------------------

    private fun report(
        records: List<Record>,
        seeded: Seeded,
    ) {
        say("seeded", "threads=${seeded.threads} rows=${seeded.rows} blankThreads=${seeded.blankThreads}")
        say("contactsPermission", context.checkSelfPermission("android.permission.READ_CONTACTS") == 0)
        say("queries_total", records.size)
        say("rows_total", records.sumOf { it.rows })
        records.forEachIndexed { index, r ->
            // The selection is a template: every value in it is a `?`.
            say("query", "i=$index uri=${r.uri} argc=${r.argc} rows=${r.rows} EMULATOR_MS=${r.ms} sel=${r.selection}")
        }
    }

    private fun say(
        key: String,
        value: Any?,
    ) {
        Log.i(TAG, "$key=$value")
    }

    // ---- the synthetic inbox --------------------------------------------------------------------------------------

    private data class Seeded(
        val threads: Int,
        val rows: Int,
        val blankThreads: Int,
    )

    private fun seed(): Seeded {
        val resolver = context.contentResolver
        resolver.delete(Telephony.Sms.CONTENT_URI, null, null)
        resolver.delete(Telephony.Mms.CONTENT_URI, null, null)
        if (threadRows().isNotEmpty()) {
            // A thread can outlive its messages; deleting the conversation row is the documented way to drop it.
            threadRows().forEach {
                resolver.delete(
                    Uri.parse("content://mms-sms/conversations/${it.first}"),
                    null,
                    null,
                )
            }
        }
        assertWithMessage("threads left after clearing the provider").that(threadRows()).isEmpty()

        // A **blank** thread is made the way the shape the owner's phone showed is made (docs/01 §3): its newest message is a
        // picture-message-style row (`m_type=132`) with **no subject** and a text part. The provider derives a thread's
        // snippet from the subject of the last row written, so no snippet is left, while the readable text sits in the part
        // table. Writing the snippet column directly is refused here (`conversations/<id>` updates the `pdu` table, which has
        // no such column), and that route is not used. The messages before it are ordinary received SMS.
        val seedStart = SystemClock.elapsedRealtime()
        val nowSeconds = System.currentTimeMillis() / MILLIS + NEWEST_AFTER_SECONDS
        val operations = mutableListOf<ContentProviderOperation>()
        var threadMs = 0L
        var mmsMs = 0L
        for (thread in 0 until threads) {
            val address = addressOf(thread)
            val threadStart = SystemClock.elapsedRealtime()
            val threadId = Telephony.Threads.getOrCreateThreadId(context, address)
            threadMs += SystemClock.elapsedRealtime() - threadStart
            val blankThread = thread < expectedBlank
            val smsCount = if (blankThread) perThread - 1 else perThread
            for (message in 0 until smsCount) {
                val newest = message == perThread - 1
                operations +=
                    ContentProviderOperation
                        .newInsert(Telephony.Sms.Inbox.CONTENT_URI)
                        .withValue(Telephony.Sms.ADDRESS, address)
                        .withValue(Telephony.Sms.THREAD_ID, threadId)
                        .withValue(Telephony.Sms.BODY, "synthetic $thread/$message")
                        // A few unread newest messages, so the unread query has something to count.
                        .withValue(Telephony.Sms.READ, if (newest && thread % UNREAD_EVERY == 0) 0 else 1)
                        .build()
                if (operations.size >= BATCH) {
                    resolver.applyBatch("sms", ArrayList(operations))
                    operations.clear()
                }
            }
            if (blankThread) {
                // Rows before it are in the provider first: the snippet follows the last row written.
                if (operations.isNotEmpty()) {
                    resolver
                        .applyBatch(
                            "sms",
                            ArrayList(operations),
                        ).also { operations.clear() }
                }
                val mmsStart = SystemClock.elapsedRealtime()
                insertTextMms(threadId, address, nowSeconds, "synthetic mms $thread")
                mmsMs += SystemClock.elapsedRealtime() - mmsStart
            }
        }
        if (operations.isNotEmpty()) resolver.applyBatch("sms", ArrayList(operations))
        say("EMULATOR_MS seeding", SystemClock.elapsedRealtime() - seedStart)
        say("EMULATOR_MS seeding_thread_creation", threadMs)
        say("EMULATOR_MS seeding_text_mms", mmsMs)

        val after = threadRows()
        return Seeded(
            threads = after.size,
            rows = after.sumOf { it.third },
            blankThreads = after.count { it.second },
        )
    }

    /** A received message of the shape `m_type=132` with no subject and one text part, as the platform's own API writes it. */
    private fun insertTextMms(
        threadId: Long,
        address: String,
        dateSeconds: Long,
        text: String,
    ) {
        val resolver = context.contentResolver
        val message =
            ContentValues().apply {
                put(Telephony.Mms.THREAD_ID, threadId)
                put(Telephony.Mms.DATE, dateSeconds)
                put(Telephony.Mms.MESSAGE_BOX, Telephony.Mms.MESSAGE_BOX_INBOX)
                put(Telephony.Mms.READ, 1)
                put(Telephony.Mms.SEEN, 1)
                put(Telephony.Mms.MESSAGE_TYPE, MMS_RETRIEVE_CONF)
                put(Telephony.Mms.CONTENT_TYPE, "application/vnd.wap.multipart.related")
                put(Telephony.Mms.MMS_VERSION, MMS_VERSION_1_2)
            }
        val id = ContentUris.parseId(requireNotNull(resolver.insert(Telephony.Mms.Inbox.CONTENT_URI, message)))
        resolver.insert(
            Uri.parse("content://mms/$id/addr"),
            ContentValues().apply {
                put(Telephony.Mms.Addr.ADDRESS, address)
                put(Telephony.Mms.Addr.TYPE, ADDRESS_FROM)
                put(Telephony.Mms.Addr.CHARSET, CHARSET_UTF8)
                put(Telephony.Mms.Addr.MSG_ID, id)
            },
        )
        resolver.insert(
            Uri.parse("content://mms/$id/part"),
            ContentValues().apply {
                put(Telephony.Mms.Part.MSG_ID, id)
                put(Telephony.Mms.Part.SEQ, 0)
                put(Telephony.Mms.Part.CONTENT_TYPE, "text/plain")
                put(Telephony.Mms.Part.CHARSET, CHARSET_UTF8)
                put(Telephony.Mms.Part.TEXT, text)
            },
        )
    }

    /** (thread id, snippet blank, message count) for every thread, read straight from the provider. */
    private fun threadRows(): List<Triple<Long, Boolean, Int>> =
        buildList {
            context.contentResolver
                .query(
                    Uri.parse("content://mms-sms/conversations?simple=true"),
                    arrayOf("_id", "snippet", "message_count"),
                    null,
                    null,
                    null,
                )?.use { c ->
                    while (c.moveToNext()) add(Triple(c.getLong(0), c.getString(1).isNullOrBlank(), c.getInt(2)))
                }
        }

    /** One in four threads is a phone number (a contact lookup each); the rest are distinct digit-free sender headers. */
    private fun addressOf(thread: Int): String =
        if (thread % NUMERIC_EVERY == 0) {
            "+9155501%05d".format(thread)
        } else {
            "XX-" + letters(thread) + "-T"
        }

    /**
     * Six letters, each from a different phone-keypad group, so that no two headers are one address to the provider: it
     * matches alphanumeric senders loosely (letters read as keypad digits, the last seven compared), and an earlier
     * generator that varied letters inside one keypad group lost two threads in a hundred to that.
     */
    private fun letters(n: Int): String {
        var rest = n
        val out = StringBuilder()
        repeat(HEADER_LENGTH) {
            out.append(KEYPAD_LETTERS[rest % KEYPAD_LETTERS.length])
            rest /= KEYPAD_LETTERS.length
        }
        return out.toString()
    }

    // ---- the recorder -----------------------------------------------------------------------------------------------

    private data class Record(
        val uri: String,
        val selection: String?,
        val argc: Int,
        val rows: Int,
        val ms: Long,
    )

    /**
     * A provider that passes every query to [real] and remembers it: which URI (authority and path only), the selection
     * template, how many arguments it carried, **how many rows came back**, and how long that took. Wrapped in a
     * resolver with [ContentResolver.wrap], so the repositories under test are the production classes, unchanged.
     */
    private class RecordingProvider(
        private val real: ContentResolver,
    ) : ContentProvider() {
        val records = CopyOnWriteArrayList<Record>()

        override fun onCreate(): Boolean = true

        override fun query(
            uri: Uri,
            projection: Array<out String>?,
            queryArgs: Bundle?,
            cancellationSignal: CancellationSignal?,
        ): Cursor? {
            val start = SystemClock.elapsedRealtime()
            val cursor = real.query(uri, projection, queryArgs, cancellationSignal)
            val rows = cursor?.count ?: 0
            records +=
                Record(
                    // Authority and the FIRST path segment only: a contacts lookup carries the number in its path
                    // (`phone_lookup/<number>`), and no number is logged (CLAUDE.md), synthetic or not.
                    uri = "${uri.authority}${uri.pathSegments.firstOrNull()?.let { "/$it" }.orEmpty()}",
                    selection = queryArgs?.getString(ContentResolver.QUERY_ARG_SQL_SELECTION),
                    argc = queryArgs?.getStringArray(ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS)?.size ?: 0,
                    rows = rows,
                    ms = SystemClock.elapsedRealtime() - start,
                )
            return cursor
        }

        override fun query(
            uri: Uri,
            projection: Array<out String>?,
            selection: String?,
            selectionArgs: Array<out String>?,
            sortOrder: String?,
        ): Cursor? =
            query(
                uri,
                projection,
                Bundle().apply {
                    putString(ContentResolver.QUERY_ARG_SQL_SELECTION, selection)
                    putStringArray(
                        ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS,
                        selectionArgs?.map { it }?.toTypedArray(),
                    )
                    putString(ContentResolver.QUERY_ARG_SQL_SORT_ORDER, sortOrder)
                },
                null,
            )

        override fun getType(uri: Uri): String? = real.getType(uri)

        override fun insert(
            uri: Uri,
            values: ContentValues?,
        ): Uri? = real.insert(uri, values)

        override fun delete(
            uri: Uri,
            selection: String?,
            selectionArgs: Array<out String>?,
        ): Int = real.delete(uri, selection, selectionArgs)

        override fun update(
            uri: Uri,
            values: ContentValues?,
            selection: String?,
            selectionArgs: Array<out String>?,
        ): Int = real.update(uri, values, selection, selectionArgs)
    }

    private companion object {
        const val TAG = "FIRSTPAINT"
        const val DEFAULT_THREADS = 50
        const val DEFAULT_PER_THREAD = 2
        const val DEFAULT_BLANK_PERCENT = 100
        const val PERCENT = 100
        const val MILLIS = 1_000L
        const val NEWEST_AFTER_SECONDS = 60L
        const val MMS_RETRIEVE_CONF = 132
        const val MMS_VERSION_1_2 = 18
        const val ADDRESS_FROM = 137
        const val CHARSET_UTF8 = 106
        const val UNREAD_EVERY = 10
        const val BATCH = 400
        const val NUMERIC_EVERY = 4
        const val KEYPAD_LETTERS = "ADGJMPTW"
        const val HEADER_LENGTH = 6
    }
}
