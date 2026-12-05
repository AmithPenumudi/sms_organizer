package app.smsorganizer.core.telephony

import android.content.Intent
import android.net.Uri

/**
 * Reads a `SENDTO`, `SEND` or `RESPOND_VIA_MESSAGE` intent into a
 * [ComposeRequest] (FR-M8, FR-M9; docs/02 §3.1).
 *
 * One parser for all three, because they differ only in who sends them: an
 * `smsto:` URI with an optional body, or shared text with no recipient. The
 * `RESPOND_VIA_MESSAGE` the call screen sends is the same shape as the `SENDTO`
 * a browser sends, and giving each its own reader would mean two places to get
 * the opaque-URI handling below wrong.
 *
 * It lives in `core:telephony` beside [HeadlessSmsSendService], which is one of
 * its two callers; the other is `MainActivity`, which may reach in here because
 * `:app` is the composition root (docs/03 §1).
 *
 * Nothing here logs. Every value it touches is a phone number or a message body,
 * which is exactly what `CLAUDE.md` forbids putting in a log.
 */
object ComposeRequestFromIntent {
    /**
     * Returns null when the intent asks for nothing: no recipient and no text.
     * There is nothing to open a composer for, and in the service's case nothing
     * to send -- an empty quick reply is a thing the call screen can produce,
     * and `SendMessage` refuses it anyway.
     */
    fun parse(intent: Intent?): ComposeRequest? {
        intent ?: return null

        // Split once, and hand both halves on still encoded. Reading the URI
        // twice would let the recipient and the body drift apart on the one
        // decision they share, which is the decision below.
        val uri = intent.data?.encodedSchemeSpecificPart.orEmpty()
        val address = address(uri.substringBefore('?'))
        val body = body(intent, uri.substringAfter('?', missingDelimiterValue = ""))

        return if (address.isEmpty() && body.isEmpty()) null else ComposeRequest(address, body)
    }

    /**
     * The recipient, from the part of the URI before any query.
     *
     * `smsto:123?body=hi` is an **opaque** URI: there is no authority and no
     * path, so everything after the colon is one undivided string and none of
     * `Uri`'s query accessors see into it -- `getQueryParameter` throws
     * `UnsupportedOperationException` on one, which a test pins, because the
     * call compiles and looks right.
     *
     * The **encoded** part, and decoded only after the string has been split.
     * `schemeSpecificPart` hands back a decoded string, so a `%26` in the URI
     * has already become a `&` by the time it is read -- and splitting that on
     * `&` cuts a body in half at a literal ampersand the user typed.
     *
     * Several recipients, separated by `,` or `;`, are allowed in an SMS URI.
     * The first is taken: sending one message to several people is group MMS,
     * which is after v1 (FR-M5), and the composer shows the recipient so the
     * user can see which one it kept.
     */
    private fun address(encoded: String): String =
        encoded
            .split(',', ';')
            .first()
            .let(Uri::decode)
            .trim()

    /**
     * The message text, from the URI's `body` first, then the two extras.
     *
     * The URI wins because it is the more specific statement: an app that put a
     * body in the URI it is sending us named it in the same breath as the
     * recipient. `sms_body` comes next -- it is the SMS-specific extra, and the
     * long-standing idiom for `SENDTO` -- and `EXTRA_TEXT` last, which is the
     * generic share extra any app may attach to anything.
     *
     * [Intent.EXTRA_TEXT] is read as a `CharSequence`, which is what it is
     * documented as. Styled text, such as a selection shared out of a browser,
     * arrives as a `Spanned`, and `getStringExtra` answers null for those.
     */
    private fun body(
        intent: Intent,
        encodedQuery: String,
    ): String =
        bodyParameter(encodedQuery)
            ?: intent.getStringExtra(EXTRA_SMS_BODY)
            ?: intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()
            ?: ""

    /**
     * The `body` field of the query, matched whole. `startsWith(BODY_PARAMETER)`
     * would also match a `bodyguard=` or a `body_id=` that happened to come
     * first, and send that app's bookkeeping as the user's message.
     */
    private fun bodyParameter(encodedQuery: String): String? =
        encodedQuery
            .split('&')
            .firstOrNull { field -> field.substringBefore('=') == BODY_PARAMETER }
            ?.substringAfter('=')
            ?.let(Uri::decode)

    /**
     * The extra Android's own SMS apps have read since before `EXTRA_TEXT` was
     * conventional. No constant for it exists in the SDK.
     */
    private const val EXTRA_SMS_BODY = "sms_body"

    private const val BODY_PARAMETER = "body"
}
