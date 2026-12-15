package app.smsorganizer.core.data

import android.content.ContentValues
import android.content.Context
import android.provider.Telephony
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowContentResolver

/**
 * The fake's own contract (docs/07 §3.16): **a comparison with NULL is not true**, as in SQL.
 *
 * `FakeTelephonyProvider` evaluated `body != ''` as true for a row whose body is NULL, which no SQLite would, so a test
 * of any rule
 * that depends on how a missing value compares would have passed for the wrong rows. A fake that is more permissive
 * than the platform
 * it stands for turns the test into decoration; this is the test that says the fake is not.
 */
@RunWith(RobolectricTestRunner::class)
class FakeTelephonyProviderNullSemanticsTest {
    private lateinit var provider: FakeTelephonyProvider

    @Before
    fun seedTheProvider() {
        provider = FakeTelephonyProvider()
        ShadowContentResolver.registerProviderInternal(Telephony.Sms.CONTENT_URI.authority, provider)
        provider.messages = listOf(row(1, body = null), row(2, body = ""), row(3, body = "x"))
    }

    private fun row(
        id: Long,
        body: String?,
    ) = mapOf<String, Any?>(
        Telephony.Sms._ID to id,
        Telephony.Sms.THREAD_ID to 1L,
        Telephony.Sms.ADDRESS to "+919876500001",
        Telephony.Sms.BODY to body,
        Telephony.Sms.DATE to 1_700_000_000_000L,
        Telephony.Sms.TYPE to Telephony.Sms.MESSAGE_TYPE_INBOX,
        Telephony.Sms.READ to 0,
        Telephony.Sms.SEEN to 0,
    )

    /** Which rows (by id) a selection reached: the ones the update set `read = 1` on. */
    private fun reached(
        selection: String,
        vararg args: String,
    ): List<Long> {
        val resolver = ApplicationProvider.getApplicationContext<Context>().contentResolver
        resolver.update(
            Telephony.Sms.CONTENT_URI,
            ContentValues().apply { put(Telephony.Sms.READ, 1) },
            selection,
            args,
        )
        return provider.messages.filter { it[Telephony.Sms.READ] == 1 }.map { it[Telephony.Sms._ID] as Long }
    }

    @Test
    fun `not-equal to the empty string reaches the row with text, not the NULL one and not the empty one`() {
        assertThat(reached("${Telephony.Sms.BODY} != ?", "")).containsExactly(3L)
    }

    /** Separates "NULL is treated as empty" from "NULL matches nothing": `!= 'x'` must still skip the NULL row. */
    @Test
    fun `not-equal to some other text does not reach a NULL either`() {
        assertThat(reached("${Telephony.Sms.BODY} != ?", "x")).containsExactly(2L)
    }

    @Test
    fun `equal to the empty string reaches the empty row and not the NULL one`() {
        assertThat(reached("${Telephony.Sms.BODY} = ?", "")).containsExactly(2L)
    }

    @Test
    fun `IN with the empty string does not reach a NULL`() {
        assertThat(reached("${Telephony.Sms.BODY} IN (?, ?)", "", "zzz")).containsExactly(2L)
    }

    @Test
    fun `a numeric comparison does not reach a NULL either`() {
        provider.messages =
            provider.messages +
            mapOf<String, Any?>(
                Telephony.Sms._ID to 4L,
                Telephony.Sms.BODY to "y",
                Telephony.Sms.DATE to null,
                Telephony.Sms.READ to 0,
            )

        assertThat(reached("${Telephony.Sms.DATE} >= ?", "0")).containsExactly(1L, 2L, 3L)
    }
}
