package app.smsorganizer.seed

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.WorkManager
import app.smsorganizer.SmsOrganizerApp
import app.smsorganizer.core.model.MessageKind
import app.smsorganizer.core.model.MessageRef
import com.google.common.truth.Truth.assertWithMessage
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Why did a message inserted into the provider **after** the first scan stay in Personal (step 2.8d, ADR-0033)? REPORT ONLY:
 * it reads, logs under `SCANPROBE`, and asserts only that it observed something. It changes nothing in the app and decides
 * nothing; `tools/smoke/seeded.sh` runs it after the watch and writes what it printed into the report.
 *
 * It separates the three possibilities that the inbox model alone cannot, because a conversation with no label at all and a
 * conversation labelled `PERSONAL` look identical in `ObserveInbox`:
 *
 * 1. **Was a scan scheduled?** `isNeeded` (true means the checkpointed scan is not complete and current, so the *visible*
 *    scan is the one that would run and catch-up would not be queued), and the state and attempt count of the two unique
 *    works, `inbox-scan` and `inbox-catchup`, read from WorkManager and re-read every [POLL_MS].
 * 2. **Is the category a written label or the fallback?** `ExplainCategory` over the newest message of each thread:
 *    `NOT_SORTED_YET` means *no label exists*; anything else is a label somebody wrote.
 * 3. **Can catch-up see these messages at all?** After the watch window, `ScanInbox.catchUp()` is called **once by hand**
 *    and the number of messages it labelled is logged, with the basis read again. A positive count with the basis now a
 *    written label says the code reaches them and what was missing is that it never ran; a zero says the checkpoint is
 *    already past them or the scan is not complete and current. **That call is an intervention, and it is last.**
 *
 * `-e watchSeconds N` (default 100): how long to watch; the catch-up is delayed 60 s after a process start
 * (`InboxCatchUpWorker.DELAY_SECONDS`), so less than about 70 is not a fair window. Counts, states and bases only; never a body.
 */
@RunWith(AndroidJUnit4::class)
class ScanCatchUpProbeTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val container get() = (context.applicationContext as SmsOrganizerApp).container

    @Test
    fun probe() {
        val watchSeconds =
            InstrumentationRegistry.getArguments().getString("watchSeconds")?.toLongOrNull() ?: DEFAULT_WATCH_S
        val start = System.currentTimeMillis()
        var last = ""
        var lines = 0
        do {
            val line = snapshot()
            if (line != last) {
                Log.i(TAG, "t=${(System.currentTimeMillis() - start) / MS}s $line")
                last = line
                lines++
            }
            Thread.sleep(POLL_MS)
        } while (System.currentTimeMillis() - start < watchSeconds * MS)
        Log.i(TAG, providerDates())
        val labelled = runBlocking { container.scanInbox.catchUp() }
        Log.i(TAG, "manualCatchUp labelled=$labelled")
        Log.i(TAG, "afterManualCatchUp ${snapshot()}")
        assertWithMessage("probe lines written").that(lines).isAtLeast(1)
    }

    private fun snapshot(): String {
        val needed = runBlocking { container.scanInbox.isNeeded() }
        return "isNeeded=$needed ${work(SCAN)} ${work(CATCH_UP)} " +
            "laterBank=${basis("AX-LATERBK")} laterPromo=${basis("BZ-LATERPR")} control=${basis("AD-OTPDMO")}"
    }

    /**
     * What the PROVIDER holds, read directly and not through the app: how old a thread's own message is, how old the provider's
     * thread row says it is, and whether the provider's thread snippet is the newest message by date or the last one written.
     * It separates "the app shows the wrong thing" from "the provider was given the rows in an order no phone produces"
     * (finding 6). Booleans and minutes only; never a body.
     */
    private fun providerDates(): String {
        val sms = android.provider.Telephony.Sms.CONTENT_URI
        val threads = android.net.Uri.parse("content://mms-sms/conversations?simple=true")
        val resolver = context.contentResolver

        fun row(
            address: String,
            order: String,
        ): Triple<Long, Long, String>? =
            resolver
                .query(sms, arrayOf("_id", "date", "thread_id", "body"), "address = ?", arrayOf(address), order)
                ?.use {
                    if (it.moveToFirst()) {
                        Triple(
                            it.getLong(1),
                            it.getLong(2),
                            it.getString(3).orEmpty(),
                        )
                    } else {
                        null
                    }
                }

        fun threadRow(threadId: Long): Pair<Long, String>? =
            resolver
                .query(threads, arrayOf("date", "snippet"), "_id = ?", arrayOf(threadId.toString()), null)
                ?.use { if (it.moveToFirst()) it.getLong(0) to it.getString(1).orEmpty() else null }

        val now = System.currentTimeMillis()
        val minutes = { ms: Long -> (now - ms) / MINUTE_MS }
        // PERSON_B: one message, written as 180 minutes old. TESTBK: two messages, the newer one written first.
        val one = row("+919000000002", "date DESC")
        val byDate = row("VM-TESTBK", "date DESC")
        val byId = row("VM-TESTBK", "_id DESC")
        val oneThread = one?.let { threadRow(it.second) }
        val twoThread = byDate?.let { threadRow(it.second) }
        return "providerDates personB: smsAgeMin=${one?.first?.let(
            minutes,
        )} threadAgeMin=${oneThread?.first?.let(minutes)} " +
            "testbk: newestByDateAgeMin=${byDate?.first?.let(
                minutes,
            )} threadAgeMin=${twoThread?.first?.let(minutes)} " +
            "threadSnippetIsNewestByDate=${twoThread?.second == byDate?.third} " +
            "threadSnippetIsLastWritten=${twoThread?.second == byId?.third}"
    }

    private fun work(name: String): String {
        val infos = runCatching { WorkManager.getInstance(context).getWorkInfosForUniqueWork(name).get() }.getOrNull()
        val states = infos?.joinToString(",") { "${it.state}/${it.runAttemptCount}" }.orEmpty()
        return "$name=[${states.ifEmpty { "none" }}]"
    }

    /** What the classifier recorded for the newest message of [address]'s thread: `NO_MESSAGE`, `NOT_SORTED_YET`, or the basis. */
    private fun basis(address: String): String {
        val id =
            context.contentResolver
                .query(
                    android.provider.Telephony.Sms.CONTENT_URI,
                    arrayOf("_id"),
                    "address = ?",
                    arrayOf(address),
                    "date DESC",
                )?.use { if (it.moveToFirst()) it.getLong(0) else null } ?: return "NO_MESSAGE"
        return runBlocking { container.explainCategory(MessageRef(id, MessageKind.SMS), false) }.basis.name
    }

    private companion object {
        const val TAG = "SCANPROBE"
        const val MS = 1000L
        const val MINUTE_MS = 60_000L
        const val POLL_MS = 10_000L
        const val DEFAULT_WATCH_S = 100L
        const val SCAN = "inbox-scan"
        const val CATCH_UP = "inbox-catchup"
    }
}
