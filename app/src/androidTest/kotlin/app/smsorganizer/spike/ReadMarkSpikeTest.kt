package app.smsorganizer.spike

import android.content.ContentValues
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.util.Base64
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.smsorganizer.SmsOrganizerApp
import app.smsorganizer.core.domain.BackupSource
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith

/**
 * A SPIKE, like [ProviderShapeSpikeTest]: asserts nothing, logs `SPIKE key=value` lines (counts and flags), synthetic data.
 *
 * The owner's question: on a phone where this app is NOT the default SMS app, does marking a thread read change the
 * provider? Seed unread messages while the app holds the role, hand the role to the previous holder, call the app's own
 * mark-read, and report what the provider holds afterwards. It does not need the UI.
 *
 * The role must NOT be held when this process starts, and the SMS permissions must have been granted before it was
 * taken (`spike.sh` does both): losing a role revokes the permissions the role granted and the platform then kills that
 * process, which is why `DefaultSmsRoleTest` pins them first. Permissions granted while no role is held carry no role
 * flag and survive.
 */
@RunWith(AndroidJUnit4::class)
class ReadMarkSpikeTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val pkg = context.packageName
    private val container get() = (context.applicationContext as SmsOrganizerApp).container

    private fun say(
        key: String,
        value: Any?,
    ) {
        Log.i(SPIKE_TAG, "$key=$value")
    }

    private fun shell(command: String): String =
        ParcelFileDescriptor
            .AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand(command))
            .bufferedReader()
            .use { it.readText() }

    private fun holder(): String =
        shell("dumpsys role")
            .lineSequence()
            .dropWhile { "name=android.app.role.SMS" !in it }
            .firstOrNull { "holders=" in it }
            ?.substringAfter("holders=")
            ?.trim()
            .orEmpty()

    /** `read` of every row of one table in one thread, as `value:count` pairs. */
    private fun readFlags(
        uri: String,
        threadId: Long,
    ): String {
        val counts = sortedMapOf<Int, Int>()
        runCatching {
            context.contentResolver
                .query(Uri.parse(uri), arrayOf("read"), "thread_id=?", arrayOf("$threadId"), null)
                ?.use { while (it.moveToNext()) counts.merge(it.getInt(0), 1, Int::plus) }
        }.onFailure { return "query-failed:${it.javaClass.simpleName}" }
        return counts.entries.joinToString(",") { "read${it.key}x${it.value}" }.ifEmpty { "none" }
    }

    private fun threadOf(address: String): Long? =
        context.contentResolver
            .query(Uri.parse("content://sms"), arrayOf("thread_id"), "address=?", arrayOf(address), null)
            ?.use { if (it.moveToFirst()) it.getLong(0) else null }

    private fun mmsThreadOf(subject: String): Long? =
        context.contentResolver
            .query(Uri.parse("content://mms"), arrayOf("thread_id"), "m_id=?", arrayOf(subject), null)
            ?.use { if (it.moveToFirst()) it.getLong(0) else null }

    @Test
    fun markingReadWhenNotTheDefaultApp() {
        say("role-holder-at-start", holder())
        say("app-is-default-at-start", container.defaultSmsApp.isDefaultSmsApp())

        // One personal thread of two unread SMS and one unread MMS, all from the same synthetic number.
        val number = "+15550100777"
        val sms =
            (1..2).joinToString("") { n ->
                """<sms protocol="0" address="$number" date="${1_700_000_100_000L + n}" """ +
                    """type="1" subject="null" """ +
                    """body="synthetic $n" toa="null" sc_toa="null" service_center="null" """ +
                    """read="0" status="-1" """ +
                    """locked="0" date_sent="0" sub_id="1" readable_date="x" contact_name="(Unknown)" />"""
            }
        val photo = Base64.encodeToString(ByteArray(500) { (it % 251).toByte() }, Base64.NO_WRAP)
        val mms =
            """<mms date="1700000200000" msg_box="1" m_id="readmark-1" """ +
                """ct_t="application/vnd.wap.multipart.related" """ +
                """read="0" seen="0" sub="null" sub_id="1" m_type="132"><parts>""" +
                """<part seq="0" ct="text/plain" name="null" chset="106" cid="&lt;t&gt;" """ +
                """cl="null" text="synthetic mms"/>""" +
                """<part seq="1" ct="image/png" name="p.png" chset="0" cid="&lt;p&gt;" """ +
                """cl="p.png" data="$photo"/>""" +
                """</parts><addrs><addr address="$number" type="137" charset="106"/></addrs></mms>"""
        val xml = "<?xml version='1.0' encoding='UTF-8'?>\n<smses count=\"3\">$sms$mms</smses>"
        say("seed", runBlocking { container.importMessages(BackupSource { xml.byteInputStream() }) })

        val thread = threadOf(number) ?: error("no thread was created")
        say("thread-has-sms-and-mms-in-one-thread", mmsThreadOf("readmark-1") == thread)
        say("before sms", readFlags("content://sms", thread))
        say("before mms", readFlags("content://mms", thread))

        // Hand the role away: to whoever held it before this run, as `DefaultSmsRoleTest` does.
        val previous =
            shell("cmd role get-role-holders android.app.role.SMS").trim().ifEmpty {
                "com.google.android.apps.messaging"
            }
        shell("cmd role remove-role-holder android.app.role.SMS $pkg")
        shell("cmd role add-role-holder android.app.role.SMS com.google.android.apps.messaging")
        Thread.sleep(3_000)
        say("role-holder-after-handover", holder())
        say("app-is-default-after-handover", container.defaultSmsApp.isDefaultSmsApp())

        // 1. The app's own action, as the notification's Mark read button calls it.
        val outcome = runCatching { runBlocking { container.markConversationRead(thread) } }
        say("markConversationRead", outcome.fold({ "returned" }, { "threw:${it.javaClass.simpleName}" }))
        say("after-app-action sms", readFlags("content://sms", thread))
        say("after-app-action mms", readFlags("content://mms", thread))

        // 2. The same write made directly, to see the platform's own answer: rows affected, or the exception.
        val values = ContentValues().apply { put("read", 1) }
        val raw =
            runCatching {
                context.contentResolver.update(
                    Uri.parse("content://sms"),
                    values,
                    "thread_id=?",
                    arrayOf("$thread"),
                )
            }
        say("raw-update-sms", raw.fold({ "rows=$it" }, { "threw:${it.javaClass.simpleName}" }))
        val rawMms =
            runCatching {
                context.contentResolver.update(
                    Uri.parse("content://mms"),
                    values,
                    "thread_id=?",
                    arrayOf("$thread"),
                )
            }
        say("raw-update-mms", rawMms.fold({ "rows=$it" }, { "threw:${it.javaClass.simpleName}" }))
        say("after-raw sms", readFlags("content://sms", thread))
        say("after-raw mms", readFlags("content://mms", thread))
    }
}
