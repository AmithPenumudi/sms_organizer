package app.smsorganizer.seed

import android.net.Uri
import android.provider.Telephony
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.smsorganizer.SmsOrganizerApp
import app.smsorganizer.core.domain.BackupSource
import app.smsorganizer.core.domain.ImportResult
import com.google.common.truth.Truth.assertWithMessage
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Does an IMPORTED backup order the inbox by import order rather than by message date? REPORT ONLY: it asserts only that the import
 * ran and wrote what the file held, and logs what the PROVIDER and the app's inbox then say, under `IMPORTORDER`.
 *
 * The lead: a message written to the provider as 184 minutes old sat in a thread row the provider dated 4 minutes old, and the
 * provider's thread snippet was the last message *written*, not the newest by date (docs/07 §5, seeded-stage observations). If the
 * app's own import writes the same way, a restore on a phone would put threads in the order they were *imported*. This runs the
 * app's real [app.smsorganizer.core.domain.ImportMessages] (not a hand-made insert) on a synthetic file, in two groups:
 *
 * - **A** threads written oldest-first by file order, and within a thread newest-first;
 * - **D** threads written newest-first by file order, and within a thread oldest-first.
 *
 * Per thread it logs how old the newest message is, how old the provider's own thread row says the thread is, and whether the
 * provider's thread snippet is the newest message by date; and for each group the order the app's inbox lists them in against the
 * order their message dates give. Ages in minutes and booleans and tags only; never a body or an address.
 *
 * The role must be held first (`tools/smoke/walk.sh` takes it). Synthetic numbers and bodies.
 */
@RunWith(AndroidJUnit4::class)
class ImportOrderProbeTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val container get() = (context.applicationContext as SmsOrganizerApp).container

    /** One thread: a tag, an address, and two messages as (minutes ago, body). */
    private class Spec(
        val tag: String,
        val address: String,
        val newerAgo: Long,
        val olderAgo: Long,
    )

    @Test
    fun probe() {
        // Group A, file order oldest thread first; group D, newest thread first. Thread date order (newest first): 3, 2, 1.
        val a =
            listOf(
                Spec("A1", "+919000010001", 60 * 24 * 10L, 60 * 24 * 11L),
                Spec(
                    "A2",
                    "+919000010002",
                    60 * 24 * 5L,
                    60 * 24 * 6L,
                ),
                Spec("A3", "+919000010003", 60 * 24L, 60 * 25L),
            )
        val d =
            listOf(
                Spec("D3", "+919000020003", 60 * 24L, 60 * 25L),
                Spec(
                    "D2",
                    "+919000020002",
                    60 * 24 * 5L,
                    60 * 24 * 6L,
                ),
                Spec("D1", "+919000020001", 60 * 24 * 10L, 60 * 24 * 11L),
            )
        val now = System.currentTimeMillis()
        // A: inside a thread the NEWER message is written first. D: the OLDER first.
        val xml =
            file(
                a.flatMap { listOf(it.sms(now, it.newerAgo, "newer"), it.sms(now, it.olderAgo, "older")) } +
                    d.flatMap { listOf(it.sms(now, it.olderAgo, "older"), it.sms(now, it.newerAgo, "newer")) },
            )
        val started = System.currentTimeMillis()
        val result = runBlocking { container.importMessages(BackupSource { xml.byteInputStream() }) }
        assertWithMessage("the import ran and wrote the file").that(result).isInstanceOf(ImportResult.Done::class.java)
        assertWithMessage(
            "rows imported",
        ).that((result as ImportResult.Done).imported).isEqualTo(a.size * 2 + d.size * 2)

        for ((group, specs) in listOf("A" to a, "D" to d)) {
            specs.forEach { Log.i(TAG, "group=$group " + thread(it, now, started)) }
            val expected = specs.sortedBy { it.newerAgo }.map { it.tag }
            val inbox =
                runBlocking {
                    withTimeout(TIMEOUT_MS) {
                        container.observeInbox().first { list ->
                            specs.all { s ->
                                list.any {
                                    it.displayName ==
                                        s.address
                                }
                            }
                        }
                    }
                }
            val actual = inbox.mapNotNull { c -> specs.firstOrNull { it.address == c.displayName }?.tag }
            Log.i(
                TAG,
                "group=$group inboxOrder=${actual.joinToString(
                    ",",
                )} dateOrder=${expected.joinToString(",")} matches=${actual == expected}",
            )
        }
    }

    private fun Spec.sms(
        now: Long,
        agoMinutes: Long,
        word: String,
    ) =
        """<sms protocol="0" address="$address" date="${now - agoMinutes * MINUTE_MS}" type="1" subject="null" body="synthetic $word $tag" read="1" status="-1" />"""

    private fun file(items: List<String>): String {
        val header = "<?xml version='1.0' encoding='UTF-8' standalone='yes' ?>"
        return "$header\n<smses count=\"${items.size}\">\n" + items.joinToString("\n") + "\n</smses>"
    }

    /** What the provider holds for [spec]'s thread, read directly. */
    private fun thread(
        spec: Spec,
        now: Long,
        started: Long,
    ): String {
        val resolver = context.contentResolver
        val newest =
            resolver
                .query(
                    Telephony.Sms.CONTENT_URI,
                    arrayOf("date", "thread_id", "body"),
                    "address = ?",
                    arrayOf(spec.address),
                    "date DESC",
                )?.use {
                    if (it.moveToFirst()) {
                        Triple(
                            it.getLong(0),
                            it.getLong(1),
                            it.getString(2).orEmpty(),
                        )
                    } else {
                        null
                    }
                }
                ?: return "tag=${spec.tag} NO_MESSAGE"
        val row =
            resolver
                .query(
                    Uri.parse("content://mms-sms/conversations?simple=true"),
                    arrayOf("date", "snippet"),
                    "_id = ?",
                    arrayOf(newest.second.toString()),
                    null,
                )?.use { if (it.moveToFirst()) it.getLong(0) to it.getString(1).orEmpty() else null }
        val newestAge = (now - newest.first) / MINUTE_MS
        val threadAge = row?.first?.let { (now - it) / MINUTE_MS }
        // The provider's own thread date in ms after the import began: equal values are a tie the inbox must break somehow.
        val threadMsAfterStart = row?.first?.minus(started)
        return "tag=${spec.tag} newestMessageAgeMin=$newestAge providerThreadAgeMin=$threadAge " +
            "providerThreadMsAfterImportStart=$threadMsAfterStart " +
            "providerSnippetIsNewestByDate=${row?.second == newest.third}"
    }

    private companion object {
        const val TAG = "IMPORTORDER"
        const val MINUTE_MS = 60_000L
        const val TIMEOUT_MS = 120_000L
    }
}
