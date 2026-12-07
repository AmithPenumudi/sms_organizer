package app.smsorganizer.core.telephony

/** A content type and the two parameters this app reads from it. */
internal class WspContentType(
    val type: String,
    val charset: Long? = null,
    val name: String? = null,
)

/**
 * Content-type-value (WAP-230-WSP §8.4.2.24). Three shapes: a well-known
 * number on its own, a media type spelt out, or a length followed by either of
 * those and then the parameters.
 *
 * The first two are the constrained forms, which carry no parameters -- and
 * which is what a phone sends for a part that needs none, so they are the
 * commonest of the three rather than an edge case.
 */
internal fun WspReader.readContentType(): WspContentType =
    when {
        peek() and HIGH_BIT != 0 -> WspContentType(wellKnownContentType(readShortInteger()))
        peek() >= TEXT_MIN -> WspContentType(readTextString())
        else -> readTypeWithParameters()
    }

/**
 * The counted form. Only the two parameters this app has a use for are kept;
 * the rest are stepped over by shape, and the declared length -- not where
 * reading the parameters happened to stop -- is what says where the value ends.
 */
private fun WspReader.readTypeWithParameters(): WspContentType {
    // The length first: `position` would be read before the call that moves it.
    val length = readValueLength().toInt()
    val end = position + length
    val type = if (peek() and HIGH_BIT != 0) wellKnownContentType(readShortInteger()) else readTextString()
    var charset: Long? = null
    var name: String? = null
    while (position < end) {
        // A parameter named in text rather than numbered is stepped over byte
        // by byte by the `else` branch: its name cannot collide with a token,
        // which always has the high bit set.
        when (readUint8()) {
            PARAM_CHARSET -> charset = readIntegerValue()
            PARAM_NAME, PARAM_FILENAME, PARAM_NAME_V14, PARAM_FILENAME_V14 -> name = readTextString()
            else -> skipValue()
        }
    }
    seekTo(end)
    return WspContentType(type, charset, name)
}

/**
 * The content type a well-known number stands for, or a name built from the
 * number itself when it is one this table does not list -- which keeps an
 * unfamiliar part distinguishable instead of mislabelling it.
 */
internal fun wellKnownContentType(code: Int): String =
    WELL_KNOWN_CONTENT_TYPES.getOrNull(code) ?: "application/vnd.wap.unknown-$code"

private const val HIGH_BIT = 0x80
private const val TEXT_MIN = 0x20
private const val PARAM_CHARSET = 0x81
private const val PARAM_NAME = 0x85
private const val PARAM_FILENAME = 0x86
private const val PARAM_NAME_V14 = 0x97
private const val PARAM_FILENAME_V14 = 0x98

/**
 * WSP's Assigned Numbers for content types (WAP-230-WSP Appendix A, table 40),
 * in order: the index is the number on the wire. Transcribed in full rather
 * than trimmed to the types an MMS usually carries, so that a part this app
 * does not display is still stored under the type it really is.
 */
private val WELL_KNOWN_CONTENT_TYPES =
    listOf(
        "*/*",
        "text/*",
        "text/html",
        "text/plain",
        "text/x-hdml",
        "text/x-ttml",
        "text/x-vCalendar",
        "text/x-vCard",
        "text/vnd.wap.wml",
        "text/vnd.wap.wmlscript",
        "text/vnd.wap.wta-event",
        "multipart/*",
        "multipart/mixed",
        "multipart/form-data",
        "multipart/byteranges",
        "multipart/alternative",
        "application/*",
        "application/java-vm",
        "application/x-www-form-urlencoded",
        "application/x-hdmlc",
        "application/vnd.wap.wmlc",
        "application/vnd.wap.wmlscriptc",
        "application/vnd.wap.wta-eventc",
        "application/vnd.wap.uaprof",
        "application/vnd.wap.wtls-ca-certificate",
        "application/vnd.wap.wtls-user-certificate",
        "application/x-x509-ca-cert",
        "application/x-x509-user-cert",
        "image/*",
        "image/gif",
        "image/jpeg",
        "image/tiff",
        "image/png",
        "image/vnd.wap.wbmp",
        "application/vnd.wap.multipart.*",
        "application/vnd.wap.multipart.mixed",
        "application/vnd.wap.multipart.form-data",
        "application/vnd.wap.multipart.byteranges",
        "application/vnd.wap.multipart.alternative",
        "application/xml",
        "text/xml",
        "application/vnd.wap.wbxml",
        "application/x-x968-cross-cert",
        "application/x-x968-ca-cert",
        "application/x-x968-user-cert",
        "text/vnd.wap.si",
        "application/vnd.wap.sic",
        "text/vnd.wap.sl",
        "application/vnd.wap.slc",
        "text/vnd.wap.co",
        "application/vnd.wap.coc",
        "application/vnd.wap.multipart.related",
        "application/vnd.wap.sia",
        "text/vnd.wap.connectivity-xml",
        "application/vnd.wap.connectivity-wbxml",
        "application/pkcs7-mime",
        "application/vnd.wap.hashed-certificate",
        "application/vnd.wap.signed-certificate",
        "application/vnd.wap.cert-response",
        "application/xhtml+xml",
        "application/wml+xml",
        "text/css",
        "application/vnd.wap.mms-message",
        "application/vnd.wap.rollover-certificate",
        "application/vnd.wap.locc+wbxml",
        "application/vnd.wap.loc+xml",
        "application/vnd.syncml.dm+wbxml",
        "application/vnd.syncml.dm+xml",
        "application/vnd.syncml.notification",
        "application/vnd.wap.xhtml+xml",
        "application/vnd.wv.csp.cir",
        "application/vnd.oma.dd+xml",
        "application/vnd.oma.drm.message",
        "application/vnd.oma.drm.content",
        "application/vnd.oma.drm.rights+xml",
        "application/vnd.oma.drm.rights+wbxml",
        "application/vnd.wv.csp+xml",
        "application/vnd.wv.csp+wbxml",
        "application/vnd.syncml.ds.notification",
        "audio/*",
        "video/*",
        "application/vnd.oma.dd2+xml",
        "application/mikey",
    )
