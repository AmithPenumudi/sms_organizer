package app.smsorganizer.seed

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.smsorganizer.SmsOrganizerApp
import app.smsorganizer.core.model.ConversationSummary
import com.google.common.truth.Truth.assertWithMessage
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Reads the inbox **the app's own `ObserveInbox` produces** over the provider [SeedInboxTest] seeded, and logs one line per
 * conversation under the tag `INBOXOBS`. REPORT ONLY: it asserts nothing about the app. The only assertion is that the
 * observation observed something (a non-empty inbox), because an observer that saw nothing would otherwise read as a clean
 * report. `tools/smoke/seeded.sh` reads the log; no verdict comes from it.
 *
 * **This is not a screen.** It is the model the screen is drawn from, so it can say which tab a conversation is in, what its
 * unread count is, what name it is given and whether the OTP code is still in its preview, and it can say nothing about how any
 * of that is drawn (clipping, contrast, a count that is correct in the model and wrong on glass). Whatever the screen shows is
 * for `tools/smoke/seeded.sh`'s screenshots and for a person.
 *
 * `-e readTimeoutSeconds N` (default 120): how long one read may wait for the first emission. A timeout is a failed run, never a
 * report: on a software-emulated image it says the emulator was slow and nothing about the app.
 *
 * `-e watchSeconds N` (default 0): keep re-reading for N seconds, one line per conversation whenever its category changed, with
 * the seconds since the start. That is the question of step 2.8d (ADR-0033): a message that arrives after the first scan has
 * finished, does it leave Personal without anybody asking? It logs counts and categories, never a body; the display name is
 * logged with long digit runs replaced, because a name can be a phone number (CLAUDE.md).
 */
@RunWith(AndroidJUnit4::class)
class ObserveSeededInboxTest {
    private val args = InstrumentationRegistry.getArguments()
    private val readTimeoutMs = (args.getString("readTimeoutSeconds")?.toLongOrNull() ?: DEFAULT_READ_TIMEOUT_S) * MS
    private val container
        get() =
            (InstrumentationRegistry.getInstrumentation().targetContext.applicationContext as SmsOrganizerApp).container

    @Test
    fun observe() {
        val watchSeconds = args.getString("watchSeconds")?.toIntOrNull() ?: 0
        val start = System.currentTimeMillis()
        val last = HashMap<Long, String>()
        var first: List<ConversationSummary> = emptyList()
        do {
            val inbox = read()
            if (first.isEmpty()) first = inbox
            val now = (System.currentTimeMillis() - start) / MS
            for (c in inbox) {
                val line = describe(c)
                if (last[c.threadId] != line) {
                    Log.i(TAG, "t=${now}s thread=${c.threadId} $line")
                    last[c.threadId] = line
                }
            }
            if (watchSeconds > 0) Thread.sleep(POLL_MS)
        } while (System.currentTimeMillis() - start < watchSeconds * MS)
        Log.i(TAG, "conversations=${first.size} lastRead=${last.size}")
        assertWithMessage("conversations the app's inbox returned (an observer that saw none observed nothing)")
            .that(first)
            .isNotEmpty()
    }

    private fun read(): List<ConversationSummary> =
        runBlocking { withTimeout(readTimeoutMs) { container.observeInbox().first() } }

    private fun describe(c: ConversationSummary): String {
        val name = c.displayName.replace(Regex("\\d{6,}"), "<num>")
        val ageMinutes = (System.currentTimeMillis() - c.timestamp) / MINUTE_MS
        val hasCode = c.snippet.contains(OTP_CODE)
        return "name=$name cat=${c.category} unread=${c.unreadCount} isRead=${c.isRead} ageMin=$ageMinutes " +
            "otpCodeInPreview=$hasCode previewBlank=${c.snippet.isBlank()}"
    }

    private companion object {
        const val TAG = "INBOXOBS"
        const val MS = 1000L
        const val MINUTE_MS = 60_000L
        const val POLL_MS = 10_000L
        const val DEFAULT_READ_TIMEOUT_S = 120L

        /** The code [SeedInboxTest] puts in its OTP message. */
        const val OTP_CODE = "483921"
    }
}
