package app.smsorganizer.spike

import android.content.ContentValues
import android.net.Uri
import android.util.Base64
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.smsorganizer.SmsOrganizerApp
import app.smsorganizer.core.domain.BackupSource
import app.smsorganizer.core.domain.ImportResult
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith

/**
 * A SPIKE, not a test: it asserts nothing, so it cannot fail a run. It writes synthetic messages into the emulator's real
 * Telephony provider as the default SMS app, then reads back what the PROVIDER made of them, and logs `SPIKE key=value` lines.
 *
 * The question it answers (docs/07 §5): does the emulator's provider leave a thread's `snippet` blank over readable messages,
 * the way it was found on a real phone (TC-READ-07)? Whether it does decides whether "blank preview" is emulator territory.
 *
 * Every value logged is a count, a flag or a synthetic id. Message text is never logged. The data is invented (CLAUDE.md).
 * The role must be held before this runs (the script grants it with `cmd role`).
 */
@RunWith(AndroidJUnit4::class)
class ProviderShapeSpikeTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val container get() = (context.applicationContext as SmsOrganizerApp).container

    private fun say(
        key: String,
        value: Any?,
    ) {
        Log.i(SPIKE_TAG, "$key=$value")
    }

    /** Thread ids and what the provider says about each: snippet blank or not, how many messages, how many unread. */
    private fun threads(): List<String> {
        val uri = Uri.parse("content://mms-sms/conversations?simple=true")
        val rows = mutableListOf<String>()
        runCatching {
            context.contentResolver
                .query(
                    uri,
                    arrayOf("_id", "snippet", "message_count", "read"),
                    null,
                    null,
                    null,
                )?.use { c ->
                    while (c.moveToNext()) {
                        val snippet = c.getString(1)
                        rows +=
                            "id=${c.getLong(
                                0,
                            )} snippetBlank=${snippet.isNullOrBlank()} count=${c.getInt(2)} read=${c.getInt(3)}"
                    }
                }
        }.onFailure { say("threads-query-failed", it.javaClass.simpleName) }
        return rows
    }

    private fun mmsFile(
        from: String,
        withText: Boolean,
        extraPart: String = "",
    ): String {
        val photo = Base64.encodeToString(ByteArray(2_000) { (it % 251).toByte() }, Base64.NO_WRAP)
        val text =
            if (withText) {
                """<part seq="0" ct="text/plain" name="null" chset="106" cid="&lt;t&gt;" cl="null" text="synthetic caption"/>"""
            } else {
                ""
            }
        return """<mms date="1700000000000" msg_box="1" m_id="spike-${from.hashCode()}" """ +
            """ct_t="application/vnd.wap.multipart.related" read="0" seen="0" sub="null" sub_id="1" m_type="132">""" +
            """<parts>$text<part seq="1" ct="image/png" name="p.png" chset="0" cid="&lt;p&gt;" """ +
            """cl="p.png" data="$photo"/>""" +
            """$extraPart</parts><addrs><addr address="$from" type="137" charset="106"/></addrs></mms>"""
    }

    private fun import(vararg elements: String): ImportResult {
        val xml = "<?xml version='1.0' encoding='UTF-8'?>\n<smses count=\"${elements.size}\">${elements.joinToString(
            "",
        )}</smses>"
        return runBlocking { container.importMessages(BackupSource { xml.byteInputStream() }) }
    }

    @Test
    fun whatTheProviderMakesOfEachShape() {
        say("default-sms-app", container.defaultSmsApp.isDefaultSmsApp())
        say("threads-before", threads().size)

        // Shape 1: ordinary SMS threads, the control. Does the provider fill a snippet at all when the default app writes?
        val sms =
            (1..3).joinToString("") { n ->
                """<sms protocol="0" address="+1555010000$n" date="${1_700_000_000_000L + n}" """ +
                    """type="1" subject="null" """ +
                    """body="synthetic $n" toa="null" sc_toa="null" service_center="null" """ +
                    """read="0" status="-1" locked="0" """ +
                    """date_sent="0" sub_id="1" readable_date="x" contact_name="(Unknown)" />"""
            }
        say("import-sms", import(sms))
        val afterSms = threads()
        say("after-sms", afterSms)

        // Shape 2: a picture message with a caption, and shape 3: a picture message with NO text part (an image-only MMS).
        say("import-mms-captioned", import(mmsFile("+15550100101", withText = true)))
        say("import-mms-image-only", import(mmsFile("+15550100102", withText = false)))
        // Shape 4: an RBM-agent sender (ADR-0029) with a bot-message JSON part named `attachment` beside the image.
        val bot =
            """<part seq="2" ct="application/vnd.gsma.botmessage.v1.0+json" name="attachment" chset="106" """ +
                """cid="&lt;b&gt;" cl="attachment" text="{}"/>"""
        say("import-mms-rbm", import(mmsFile("acme_parcel_x1y2z3_agent@rbm.goog", withText = false, extraPart = bot)))
        val afterMms = threads()
        say("after-mms", afterMms)
        say("blank-snippet-threads", afterMms.count { "snippetBlank=true" in it })

        // Can a thread's snippet be blanked from here, to build the shape Google Messages leaves? Log what the provider says.
        val target = afterSms.firstOrNull()?.substringAfter("id=")?.substringBefore(' ')
        if (target != null) {
            val values = ContentValues().apply { put("snippet", "") }
            val outcome =
                runCatching {
                    context.contentResolver.update(
                        Uri.parse("content://mms-sms/conversations/$target"),
                        values,
                        null,
                        null,
                    )
                }
            say("blank-snippet-by-update", outcome.fold({ "rows=$it" }, { "refused:${it.javaClass.simpleName}" }))
            say("after-update", threads())
        }
    }
}
