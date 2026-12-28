package app.smsorganizer.seed

import android.content.ContentValues
import android.net.Uri
import android.provider.Telephony
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.smsorganizer.SmsOrganizerApp
import app.smsorganizer.core.classifier.SenderKind
import app.smsorganizer.core.classifier.SenderParser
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

    /** One synthetic message: who, what, how long ago, and whether it is already read. */
    private class Seed(
        val address: String,
        val body: String,
        val minutesAgo: Int,
        val read: Boolean,
    )

    /** Returns how many SMS rows were written (the MMS is separate: it is counted from `content://mms`). */
    private fun seedInitial(): Int {
        // Minutes ago, so the inbox order is the same on every run.
        val otp = "483921 is your OTP for login to DemoApp. Valid for 10 minutes. Do not share it with anyone."
        val debit =
            "Rs.2,500.00 debited from a/c XX1234 on 15-12-26 at TESTSHOP. " +
                "Avl bal Rs.10,000.00. Not you? Call 1800-000-0000"
        val credit =
            "Rs.1,200.00 credited to a/c XX1234 on 14-12-26 by UPI ref 000000000001. " +
                "Avl bal Rs.12,500.00"
        val bank2 =
            "Rs.300.00 debited from a/c XX1234 on 15-12-26 at TESTSHOP. " +
                "Avl bal Rs.9,700.00. Not you? Call 1800-000-0000"
        val promo =
            "Big sale at Shoply! Flat 50% off on everything this weekend. " +
                "Shop now: shoply.example/sale T&C apply"
        val seeds =
            mutableListOf(
                // A person with three unread messages: the unread badge on a row.
                Seed(PERSON_A, "Are we still on for tomorrow?", 5, false),
                Seed(PERSON_A, "I can bring the documents", 6, false),
                Seed(PERSON_A, "Hey, it is me", 7, false),
                // A second person, read.
                Seed(PERSON_B, "Call me when you are free", 60 * 3, true),
                // An OTP: masked in the list, offered as a chip in the thread.
                Seed("AD-OTPDMO", otp, 20, false),
                // A promotional sender.
                Seed("BZ-SHOPLY", promo, 90, false),
                // Senders for the blocking walk (step 2.8o): one brand reached by two operator routes (TC-BLK-02), and the short
                // code 56767 beside a DLT header whose brand is the same digits (TC-BLK-03, docs/04 §3). Both brands are two to
                // six characters, because a header outside that shape is classified DEFAULT (docs/07 §5, the seven-character trap). The pair is
                // written further down, at the bottom of Transactions, so that blocking is judged on a row below the fold (step 2.14).
                Seed("AX-56767-T", bank2, 57, false),
                Seed("56767", promo, 58, false),
            )
        // One thread of twenty messages (the newestByThread shape): all read but the newest two.
        for (i in 1..LONG_THREAD) {
            seeds +=
                Seed(
                    "VM-LONGCO",
                    "Statement notice $i of $LONG_THREAD: your synthetic account summary is ready. Ref ${1000 + i}.",
                    60 * 24 * 2 + (LONG_THREAD - i) * 10,
                    i <= LONG_THREAD - 2,
                )
        }
        // Step 2.14: Transactions is longer than one screen, with VM-TESTBK and the two blocking senders at the BOTTOM, so that the walk has to scroll on a
        // real screen. The provider stamps a thread "now", to the second, whatever date the message carries (docs/07 §5), and the list is
        // newest first: so VM-TESTBK is written first, then the rows under the fold, then everything the walk finds on the first screen,
        // with a pause of just over a second between the three groups. Two pauses, not one per sender: that stretched the seeding past the
        // app's first scan (run 51085524485).
        val target =
            listOf(
                Seed("VM-TESTBK", debit, 45, false),
                Seed("VM-TESTBK", credit, 60 * 26, false),
                Seed("VM-BLKTST", bank2, 55, false),
                Seed("AX-BLKTST", bank2, 56, false),
            )
        val below = BELOW_THE_FOLD.map { Seed(it, bank2, 100, false) }
        var n = target.sumOf { sms(it) }
        Thread.sleep(THREAD_GAP_MS)
        n += below.sumOf { sms(it) }
        Thread.sleep(THREAD_GAP_MS)
        n += seeds.sumOf { sms(it) }
        seedAgent()
        logThreadStamps()
        return n
    }

    /** Report only: do the threads hold distinct stamps? Counts and spans, never an address or a body. */
    private fun logThreadStamps() {
        val uri = Uri.parse("content://mms-sms/conversations?simple=true")
        val stamps = mutableListOf<Long>()
        resolver.query(uri, arrayOf("_id", "date"), null, null, "date DESC")?.use { c ->
            while (c.moveToNext()) stamps += c.getLong(1)
        }
        val span = (stamps.maxOrNull() ?: 0) - (stamps.minOrNull() ?: 0)
        Log.i(TAG, "threadStamps threads=${stamps.size} distinct=${stamps.toSet().size} spanMs=$span")
    }

    private fun seedLater(): Int {
        val debit =
            "Rs.500.00 debited from a/c XX1234 on 16-12-26 at LATERSHOP. " +
                "Avl bal Rs.9,500.00. Not you? Call 1800-000-0000"
        val promo = "Flash sale at Laterpr! Up to 70% off, today only. Shop now: laterpr.example/sale T&C apply"
        return sms(Seed("AX-LATEBK", debit, 0, false)) + sms(Seed("BZ-LATEPR", promo, 0, false))
    }

    private fun sms(seed: Seed): Int {
        // A sender the parser cannot read is classified by DEFAULT (Personal) by rules that are working, and the result looks exactly like a
        // labelling bug: a header whose brand is not 2-6 characters is UNKNOWN (SenderParser). Found the hard way with a 7-character brand.
        assertWithMessage("the seeded sender '${seed.address}' parses as something other than UNKNOWN")
            .that(SenderParser.parse(seed.address).kind)
            .isNotEqualTo(SenderKind.UNKNOWN)
        val values =
            ContentValues().apply {
                put(Telephony.Sms.ADDRESS, seed.address)
                put(Telephony.Sms.BODY, seed.body)
                put(Telephony.Sms.DATE, System.currentTimeMillis() - seed.minutesAgo * 60_000L)
                put(Telephony.Sms.READ, if (seed.read) 1 else 0)
                put(Telephony.Sms.SEEN, if (seed.read) 1 else 0)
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

        /** Transactional senders that only make the list longer than a screen (step 2.14); unread, so "mark all read" reaches them. */
        val BELOW_THE_FOLD = listOf("AD-FILLAA", "AD-FILLBB", "AD-FILLCC", "AD-FILLDD")

        /** Longer than the provider's one-second thread stamp. */
        const val THREAD_GAP_MS = 1_100L
        const val PERSON_A = "+919000000001"
        const val PERSON_B = "+919000000002"
        const val AGENT = "demo_business_agent@rbm.goog"

        /** The unpadded base32 of [AGENT] (RFC 4648, upper case), which is what the thread's canonical address holds (ADR-0030). */
        const val AGENT_ENCODED = "MRSW2327MJ2XG2LOMVZXGX3BM5SW45CAOJRG2LTHN5XWO"
    }
}
