package app.smsorganizer.debug

import android.net.Uri
import android.os.Build
import android.provider.Telephony
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import com.google.common.truth.Truth.assertThat
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * **TC-SIM-09..** (docs/07 §3.8, step 2.8g, ADR-0035): an alphanumeric sender, which the emulator console cannot send,
 * delivered
 * through the real `SmsDeliverReceiver` on a real emulator with a real Telephony provider and real Room, and what the
 * provider
 * holds afterwards. These are the cases the JVM tests cannot make: the provider is the platform's, not a fake.
 *
 * **What they do not cover, said where it can be read:** the receiver runs its `goAsync()`-is-null branch (an in-
 * process call is not
 * a broadcast), so the lifecycle of a real `PendingResult` is not exercised (TC-RX-02/03 stay device rows), and the
 * radio, the OS
 * choosing this app as the `SMS_DELIVER` target and `BROADCAST_SMS` are not in the path. Every sender and body is
 * invented.
 *
 * Needs the SMS role (the rule grants it and gives it back), so it is API 29 and up like `DefaultSmsRoleTest`.
 */
@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = Build.VERSION_CODES.Q)
class SimulateIncomingSmsInstrumentedTest {
    @get:Rule
    val role = SmsRoleHeld()

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val unique = "sim-${System.nanoTime()}"
    private val sent = mutableListOf<String>()

    @After
    fun cleanUp() {
        // The app holds the role until the rule gives it back, so it may delete what it wrote.
        sent.forEach { body ->
            runCatching { context.contentResolver.delete(Telephony.Sms.CONTENT_URI, "body = ?", arrayOf(body)) }
        }
    }

    private data class Row(
        val address: String,
        val body: String,
        val type: Int,
        val dateSent: Long,
    )

    private fun deliver(
        sender: String,
        body: String,
        sentAt: Long = SENT_AT,
    ): String {
        sent += body
        SimulateIncomingSms.deliver(context, sender, body, sentAt)
        return body
    }

    /**
     * The receiver does its work on the application scope, after `onReceive` has returned: poll until the row is there.
     */
    private fun rowsFor(body: String): List<Row> {
        val deadline = System.currentTimeMillis() + WAIT_MS
        while (true) {
            val rows = query(body)
            if (rows.isNotEmpty() || System.currentTimeMillis() > deadline) return rows
            Thread.sleep(POLL_MS)
        }
    }

    private fun query(body: String): List<Row> =
        context.contentResolver
            .query(
                Uri.parse("content://sms"),
                arrayOf(Telephony.Sms.ADDRESS, Telephony.Sms.BODY, Telephony.Sms.TYPE, Telephony.Sms.DATE_SENT),
                "body = ?",
                arrayOf(body),
                null,
            )?.use { cursor ->
                buildList {
                    while (cursor.moveToNext()) {
                        add(
                            Row(cursor.getString(0), cursor.getString(1), cursor.getInt(2), cursor.getLong(3)),
                        )
                    }
                }
            }.orEmpty()

    @Test
    fun a_DLT_header_is_stored_in_the_inbox_as_it_was_sent() {
        val body = deliver("AX-HDFCBK-T", "Rs 500 debited from a/c XX1234 $unique")

        val row = rowsFor(body).single()

        assertThat(row.address).isEqualTo("AX-HDFCBK-T")
        assertThat(row.type).isEqualTo(Telephony.Sms.MESSAGE_TYPE_INBOX)
        assertThat(row.dateSent).isEqualTo(SENT_AT / 1000 * 1000)
    }

    @Test
    fun a_short_code_and_a_number_arrive_as_themselves() {
        val short = deliver("56767", "Your code is 482915 $unique a")
        val number = deliver("+919876500000", "On my way $unique b")

        assertThat(rowsFor(short).single().address).isEqualTo("56767")
        assertThat(rowsFor(number).single().address).isEqualTo("+919876500000")
    }

    @Test
    fun a_message_in_two_parts_is_one_row_with_the_whole_body() {
        val body =
            deliver(
                "AX-HDFCBK-T",
                (0 until 300).joinToString("") { ((it % 26) + 'a'.code).toChar().toString() } + unique,
            )

        val rows = rowsFor(body)

        assertThat(rows).hasSize(1)
        assertThat(rows.single().body).isEqualTo(body)
    }

    @Test
    fun a_body_in_another_script_is_stored_whole() {
        val body = deliver("AX-HDFCBK-T", "नमस्ते $unique")

        assertThat(rowsFor(body).single().body).isEqualTo(body)
    }

    private companion object {
        /** 2026-12-01T09:30:15Z. */
        const val SENT_AT = 1_796_117_415_000L
        const val WAIT_MS = 15_000L
        const val POLL_MS = 250L
    }
}
