package app.smsorganizer.core.telephony

import android.content.Intent
import android.net.Uri
import android.telephony.TelephonyManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * TC-TX-05 and the reading half of TC-TX-06 (docs/07 §3.8): what another app
 * hands us when it asks this one to write a message.
 *
 * Robolectric rather than plain JUnit because `Uri` and `Intent` are the things
 * under test, and both are Android classes with real parsing behind them --
 * stubbing them would mean asserting against our own idea of how a `smsto:`
 * URI splits, which is exactly the thing that gets this wrong.
 */
@RunWith(RobolectricTestRunner::class)
class ComposeRequestFromIntentTest {
    @Test
    fun `a sendto URI carries the recipient and the body`() {
        val request = parse(Intent.ACTION_SENDTO, "smsto:123?body=hi")

        assertEquals(ComposeRequest(address = "123", body = "hi"), request)
    }

    @Test
    fun `every scheme the manifest filters on is read the same way`() {
        val schemes = listOf("sms", "smsto", "mms", "mmsto")

        val parsed = schemes.map { scheme -> parse(Intent.ACTION_SENDTO, "$scheme:123?body=hi") }

        assertEquals(List(schemes.size) { ComposeRequest(address = "123", body = "hi") }, parsed)
    }

    @Test
    fun `a recipient with no message opens the composer anyway`() {
        val request = parse(Intent.ACTION_SENDTO, "smsto:+919876500000")

        assertEquals(ComposeRequest(address = "+919876500000", body = ""), request)
    }

    @Test
    fun `a percent-encoded recipient is decoded`() {
        val request = parse(Intent.ACTION_SENDTO, "smsto:%2B919876500000")

        assertEquals("+919876500000", request?.address)
    }

    @Test
    fun `a body is decoded, spaces and ampersands included`() {
        val request = parse(Intent.ACTION_SENDTO, "smsto:123?body=tea%20%26%20biscuits")

        assertEquals("tea & biscuits", request?.body)
    }

    /**
     * The first trap this parser exists for. `smsto:123?body=hi` is an *opaque*
     * URI -- everything after the colon is one scheme-specific part -- and
     * Android's query parsing only works on hierarchical ones. The obvious call
     * does not return null, it throws, so a composer written that way would
     * crash on the first `SENDTO` that carried a body.
     */
    @Test(expected = UnsupportedOperationException::class)
    fun `the platform's own query parsing cannot read a smsto body`() {
        Uri.parse("smsto:123?body=hi").getQueryParameter("body")
    }

    /**
     * The second trap, and the reason the parser reads the *encoded* part.
     * `schemeSpecificPart` decodes before handing the string over, so a `%26`
     * is already a `&` by the time the query is split on `&` -- and the body
     * above came back as "tea" until this test said otherwise.
     */
    @Test
    fun `a decoded scheme-specific part would cut this body in half`() {
        val decoded = Uri.parse("smsto:123?body=tea%20%26%20biscuits").schemeSpecificPart

        assertEquals("123?body=tea & biscuits", decoded)
    }

    @Test
    fun `the sms_body extra is read`() {
        val intent = Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:123")).putExtra("sms_body", "from an extra")

        assertEquals(ComposeRequest(address = "123", body = "from an extra"), ComposeRequestFromIntent.parse(intent))
    }

    @Test
    fun `shared text with no recipient is a message waiting for one`() {
        val intent =
            Intent(Intent.ACTION_SEND)
                .setType("text/plain")
                .putExtra(Intent.EXTRA_TEXT, "look at this")

        assertEquals(ComposeRequest(address = "", body = "look at this"), ComposeRequestFromIntent.parse(intent))
    }

    /**
     * `EXTRA_TEXT` is documented as a `CharSequence`, and a styled share -- text
     * selected from a web page, say -- really does arrive as a `Spanned`.
     * Reading it with `getStringExtra` returns null for those.
     */
    @Test
    fun `shared text that is not a String is still read`() {
        val styled: CharSequence = android.text.SpannableString("styled")
        val intent = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, styled)

        assertEquals("styled", ComposeRequestFromIntent.parse(intent)?.body)
    }

    /**
     * Matched whole, not by prefix: another app's own bookkeeping parameter
     * that happens to start with "body" would otherwise be sent as the user's
     * message.
     */
    @Test
    fun `a parameter that merely starts with body is not the body`() {
        val request = parse(Intent.ACTION_SENDTO, "smsto:123?bodyguard=no&body=the%20real%20one")

        assertEquals("the real one", request?.body)
    }

    /**
     * The recipient is split before it is decoded, the same rule the body
     * follows. Decoded first, an encoded separator would be taken for a real
     * one and the address cut off at it.
     */
    @Test
    fun `an encoded separator in a recipient does not split it`() {
        val request = parse(Intent.ACTION_SENDTO, "smsto:123%2C456")

        assertEquals("123,456", request?.address)
    }

    @Test
    fun `the URI's own body wins over an extra`() {
        val intent =
            Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:123?body=from%20the%20uri"))
                .putExtra("sms_body", "from an extra")
                .putExtra(Intent.EXTRA_TEXT, "from the share extra")

        assertEquals("from the uri", ComposeRequestFromIntent.parse(intent)?.body)
    }

    /**
     * An SMS URI may name several recipients. v1 sends to one: a message to
     * several people is group MMS, which FR-M5 puts after v1. Taking the first
     * is the honest failure -- the composer opens with a recipient the user can
     * see and correct, rather than silently sending to only one of several they
     * think they addressed.
     */
    @Test
    fun `the first of several recipients is taken`() {
        val request = parse(Intent.ACTION_SENDTO, "smsto:111,222;333")

        assertEquals("111", request?.address)
    }

    @Test
    fun `surrounding whitespace is not part of a phone number`() {
        val request = parse(Intent.ACTION_SENDTO, "smsto:%20123%20?body=%20hi%20")

        assertEquals(ComposeRequest(address = "123", body = " hi "), request)
    }

    @Test
    fun `an intent with neither a recipient nor a message is nothing to compose`() {
        assertNull(ComposeRequestFromIntent.parse(Intent(Intent.ACTION_SENDTO)))
    }

    @Test
    fun `a launch is not a compose request`() {
        assertNull(ComposeRequestFromIntent.parse(Intent(Intent.ACTION_MAIN)))
    }

    @Test
    fun `no intent at all is nothing to compose`() {
        assertNull(ComposeRequestFromIntent.parse(null))
    }

    /** What the call screen sends (FR-M9), which is the same shape. */
    @Test
    fun `a respond-via-message intent is read like any other`() {
        val intent =
            Intent(TelephonyManager.ACTION_RESPOND_VIA_MESSAGE, Uri.parse("smsto:123"))
                .putExtra(Intent.EXTRA_TEXT, "can't talk now")

        assertEquals(ComposeRequest(address = "123", body = "can't talk now"), ComposeRequestFromIntent.parse(intent))
    }

    private fun parse(
        action: String,
        uri: String,
    ) = ComposeRequestFromIntent.parse(Intent(action, Uri.parse(uri)))
}
