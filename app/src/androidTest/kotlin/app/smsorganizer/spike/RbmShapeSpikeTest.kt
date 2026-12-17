package app.smsorganizer.spike

import android.content.ContentValues
import android.net.Uri
import android.provider.Telephony
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.smsorganizer.SmsOrganizerApp
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Test
import org.junit.runner.RunWith

/**
 * A SPIKE, like the others: asserts nothing, logs `SPIKE key=value` lines. Synthetic data; the agent is invented.
 *
 * The shape found on a real phone (docs/07 TC-READ-07, ADR-0029 and its addition): a thread whose CANONICAL ADDRESS is the
 * unpadded base32 of the whole agent URI, over an MMS whose `addr` row holds the plain URI, with a readable text part and a
 * blank thread snippet. It is written here by the raw provider API as the default app, the way another messaging app writes
 * it, not through this app's import path (which makes the thread from the MMS's own addresses).
 *
 * It then reports what the provider holds and what THIS APP's inbox makes of it.
 */
@RunWith(AndroidJUnit4::class)
class RbmShapeSpikeTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val container get() = (context.applicationContext as SmsOrganizerApp).container

    private fun say(
        key: String,
        value: Any?,
    ) {
        Log.i(SPIKE_TAG, "$key=$value")
    }

    /** RFC 4648 base32 of [text], upper case, no padding. */
    private fun base32(text: String): String {
        val alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"
        val out = StringBuilder()
        var buffer = 0
        var bits = 0
        for (byte in text.toByteArray()) {
            buffer = (buffer shl 8) or (byte.toInt() and 0xFF)
            bits += 8
            while (bits >= 5) {
                out.append(alphabet[(buffer shr (bits - 5)) and 31])
                bits -= 5
            }
        }
        if (bits > 0) out.append(alphabet[(buffer shl (5 - bits)) and 31])
        return out.toString()
    }

    @Test
    fun anAgentThreadWhoseCanonicalAddressIsBase32() {
        say("default-sms-app", container.defaultSmsApp.isDefaultSmsApp())
        val agent = "acme_parcel_x1y2z3_agent@rbm.goog"
        val encoded = base32(agent)
        say("agent-uri-has-at-sign", '@' in agent)
        say("encoded-has-at-sign", '@' in encoded)

        val thread = Telephony.Threads.getOrCreateThreadId(context, setOf(encoded))
        say("thread-created-from-encoded-recipient", thread)

        val resolver = context.contentResolver
        val values =
            ContentValues().apply {
                put("thread_id", thread)
                put("date", 1_700_000_300L)
                put("msg_box", 1)
                put("m_type", 132)
                put("read", 0)
                put("seen", 0)
                put("ct_t", "application/vnd.wap.multipart.related")
                put("m_id", "rbm-spike-1")
            }
        val mms = resolver.insert(Uri.parse("content://mms"), values)
        say("mms-inserted", mms != null)
        val id = mms?.lastPathSegment
        if (id != null) {
            val addr =
                ContentValues().apply {
                    put("address", agent)
                    put("type", 137)
                    put("charset", 106)
                }
            say("addr-inserted", resolver.insert(Uri.parse("content://mms/$id/addr"), addr) != null)
            val text =
                ContentValues().apply {
                    put("mid", id.toLong())
                    put("ct", "text/plain")
                    put("chset", 106)
                    put("text", "synthetic alert text")
                }
            say("text-part-inserted", resolver.insert(Uri.parse("content://mms/$id/part"), text) != null)
        }

        // What the PROVIDER holds.
        resolver
            .query(
                Uri.parse("content://mms-sms/conversations?simple=true"),
                arrayOf("_id", "snippet", "recipient_ids"),
                "_id=?",
                arrayOf("$thread"),
                null,
            )?.use {
                if (it.moveToFirst()) {
                    say("provider-snippet-blank", it.getString(1).isNullOrBlank())
                    say("provider-recipient-ids", it.getString(2))
                }
            }
        resolver
            .query(Uri.parse("content://mms-sms/canonical-addresses"), arrayOf("_id", "address"), null, null, null)
            ?.use {
                while (it.moveToNext()) {
                    val address = it.getString(1)
                    say("canonical-address-is-the-encoded-form", address == encoded)
                    say("canonical-address-is-the-plain-uri", address == agent)
                }
            }
        resolver
            .query(Uri.parse("content://mms/$id/addr"), arrayOf("address", "type"), null, null, null)
            ?.use {
                while (it.moveToNext()) {
                    say(
                        "mms-addr-row-is-the-plain-uri type=${it.getInt(1)}",
                        it.getString(0) == agent,
                    )
                }
            }

        // What this APP's inbox makes of it.
        val rows =
            runBlocking {
                withTimeout(30_000) {
                    container.observeInbox().first { list ->
                        list.any {
                            it.threadId ==
                                thread
                        }
                    }
                }
            }
        val row = rows.first { it.threadId == thread }
        say("app-displayName", row.displayName)
        say("app-displayName-is-the-encoded-form", row.displayName == encoded)
        say("app-displayName-is-empty", row.displayName.isEmpty())
        say("app-snippet", row.snippet)
        say("app-category", row.category)
    }
}
