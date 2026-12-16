package app.smsorganizer.seed

import android.content.ContentValues
import android.net.Uri
import android.provider.Telephony
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.smsorganizer.SmsOrganizerApp
import com.google.common.truth.Truth.assertWithMessage
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Writes a **synthetic** inbox into the emulator's real Telephony provider so that the emulator job opens the app on an inbox
 * with something in it (docs/07 §5, "The emulator job's seeding stage"). It is a fixture, not a test: it asserts only that the
 * seeding produced what it was asked for, because a run that seeded less would otherwise look at a smaller inbox and report on it
 * as if nothing were wrong. `tools/smoke/seeded.sh` drives it and decides nothing from what it writes.
 *
 * **Why instrumentation and not `adb shell content insert`:** the shell is not the default SMS app, and the provider accepts its
 * insert with no error and stores nothing (docs/07 §5.1; observed again on an API 34 image). The app must hold the SMS role for
 * the writes below to land, which the script arranges and which is checked first.
 *
 * `-e phase initial` (default) writes the inbox the app is first shown. `-e phase later` writes two more messages **after** the
 * first scan has finished, for the question step 2.8d (ADR-0033) is supposed to answer: does the scan look again.
 *
 * Everything here is invented: the senders are DLT-shaped but name no brand, the numbers are in the range reserved for nothing
 * the owner has, the codes are not codes. Nothing is logged but counts (CLAUDE.md).
 */
@RunWith(AndroidJUnit4::class)
class SeedInboxTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val resolver = context.contentResolver
    private val phase = InstrumentationRegistry.getArguments().getString("phase") ?: "initial"

    @Test
    fun seed() {
        val container = (context.applicationContext as SmsOrganizerApp).container
        assertWithMessage("the app holds the SMS role (the provider drops a write from any other app)")
            .that(container.defaultSmsApp.isDefaultSmsApp())
            .isTrue()
        val before = rowCount()
        val expected =
            when (phase) {
                "initial" -> seedInitial()
                "later" -> seedLater()
                else -> error("unknown phase '$phase'")
            }
        val after = rowCount()
        Log.i(TAG, "phase=$phase rowsBefore=$before rowsAfter=$after rowsWritten=${after - before} expected=$expected")
        assertWithMessage("rows the provider holds after seeding, beyond what it held before")
            .that(after - before)
            .isEqualTo(expected)
    }

    /** Returns how many rows were written (an MMS is not one of them: it is counted from `content://mms`). */
    private fun seedInitial(): Int {
        var n = 0
        // Newest first by construction: minutes ago, so the inbox order is the same on every run.
        // A person with three unread messages: the unread badge on a row.
        n += sms("+919000000001", "Are we still on for tomorrow?", minutesAgo = 5, read = false)
        n += sms("+919000000001", "I can bring the documents", minutesAgo = 6, read = false)
        n += sms("+919000000001", "Hey, it is me", minutesAgo = 7, read = false)
        // A second person, read.
        n += sms("+919000000002", "Call me when you are free", minutesAgo = 60 * 3, read = true)
        // An OTP: the code must be masked in the list and offered as a chip in the thread.
        n += sms("AD-OTPDMO", "483921 is your OTP for login to DemoApp. Valid for 10 minutes. Do not share it with anyone.", minutesAgo = 20, read = false)
        // A bank-style transactional sender, two messages.
        n += sms("VM-TESTBK", "Rs.2,500.00 debited from a/c XX1234 on 15-12-26 at TESTSHOP. Avl bal Rs.10,000.00. Not you? Call 1800-000-0000", minutesAgo = 45, read = false)
        n += sms("VM-TESTBK", "Rs.1,200.00 credited to a/c XX1234 on 14-12-26 by UPI ref 000000000001. Avl bal Rs.12,500.00", minutesAgo = 60 * 26, read = false)
        // A promotional sender.
        n += sms("BZ-SHOPLY", "Big sale at Shoply! Flat 50% off on everything this weekend. Shop now: shoply.example/sale T&C apply", minutesAgo = 90, read = false)
        // One thread of twenty messages (the newestByThread shape): none unread but the newest two.
        for (i in 1..LONG_THREAD) {
            n += sms(
                "VM-LONGCO",
                "Statement notice $i of $LONG_THREAD: your synthetic account summary is ready. Ref ${1000 + i}.",
                minutesAgo = 60 * 24 * 2 + (LONG_THREAD - i) * 10,
                read = i <= LONG_THREAD - 2,
            )
        }
        seedAgent()
        return n
    }

    private fun seedLater(): Int =
        sms("AX-LATERBK", "Rs.500.00 debited from a/c XX1234 on 16-12-26 at LATERSHOP. Avl bal Rs.9,500.00. Not you? Call 1800-000-0000", minutesAgo = 0, read = false) +
            sms("BZ-LATERPR", "Flash sale at Laterpr! Up to 70% off, today only. Shop now: laterpr.example/sale T&C apply", minutesAgo = 0, read = false)

    private fun sms(
        address: String,
        body: String,
        minutesAgo: Int,
        read: Boolean,
    ): Int {
        val values =
            ContentValues().apply {
                put(Telephony.Sms.ADDRESS, address)
                put(Telephony.Sms.BODY, body)
                put(Telephony.Sms.DATE, System.currentTimeMillis() - minutesAgo * 60_000L)
                put(Telephony.Sms.READ, if (read) 1 else 0)
                put(Telephony.Sms.SEEN, if (read) 1 else 0)
                put(Telephony.Sms.TYPE, Telephony.Sms.MESSAGE_TYPE_INBOX)
            }
        return if (resolver.insert(Telephony.Sms.Inbox.CONTENT_URI, values) != null) 1 else 0
    }

    /**
     * An RBM business agent the way the owner's phone holds one (ADR-0029, ADR-0030): a thread whose canonical address is the
     * unpadded base32 of the agent URI, over an MMS whose `addr` row holds the plain URI, with a readable text part. The agent is
     * invented.
     */
    private fun seedAgent() {
        val thread = Telephony.Threads.getOrCreateThreadId(context, setOf(AGENT_ENCODED))
        val mms =
            resolver.insert(
                Uri.parse("content://mms"),
                ContentValues().apply {
                    put("thread_id", thread)
                    put("date", (System.currentTimeMillis() - 30 * 60_000L) / 1000)
                    put("msg_box", 1)
                    put("m_type", 132)
                    put("read", 0)
                    put("seen", 0)
                    put("ct_t", "application/vnd.wap.multipart.related")
                    put("m_id", "seed-agent-$thread")
                },
            )
        val id = checkNotNull(mms).lastPathSegment!!
        resolver.insert(
            Uri.parse("content://mms/$id/addr"),
            ContentValues().apply {
                put("address", AGENT)
                put("type", 137)
                put("charset", 106)
            },
        )
        resolver.insert(
            Uri.parse("content://mms/$id/part"),
            ContentValues().apply {
                put("mid", id.toLong())
                put("ct", "text/plain")
                put("chset", 106)
                put("text", "Your demo parcel is out for delivery today. Track it: demo.example/track")
            },
        )
        Log.i(TAG, "agentThread written=1")
    }

    private fun rowCount(): Int =
        resolver.query(Telephony.Sms.CONTENT_URI, arrayOf("_id"), null, null, null)?.use { it.count } ?: -1

    private companion object {
        const val TAG = "SEED"
        const val LONG_THREAD = 20
        const val AGENT = "demo_business_agent@rbm.goog"

        /** The unpadded base32 of [AGENT] (RFC 4648, upper case), which is what the thread's canonical address holds (ADR-0030). */
        const val AGENT_ENCODED = "MRSW2327MJ2XG2LOMVZXGX3BM5SW45CAOJRG2LTHN5XWO"
    }
}
