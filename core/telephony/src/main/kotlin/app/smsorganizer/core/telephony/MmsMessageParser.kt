package app.smsorganizer.core.telephony

import java.util.Base64

/**
 * Reads an `M-Retrieve.conf`: the message the carrier hands back when the
 * download finishes.
 *
 * Its headers are encoded exactly like a notification's (`MmsNotificationParser`),
 * with one structural difference that the whole reader hangs on: the spec puts
 * `Content-Type` last, so the first `Content-Type` found ends the headers and
 * everything after it is body. There is no length to check it against -- the
 * header order *is* the frame.
 *
 * Reference: OMA-TS-MMS_ENC-V1_3 §6.3 and §7.3, WAP-230-WSP §8.5.2 for the
 * multipart layout.
 */
internal object MmsMessageParser {
    /**
     * @param receivedAt stands in for a missing `Date`, so that a message
     *   always has a time to sort by.
     * @return the message, or `null` if these bytes are not a readable
     *   `M-Retrieve.conf`. Never throws: a malformed PDU is an ordinary thing
     *   for a carrier to send, not a crash in the receive path.
     */
    fun parse(
        pdu: ByteArray,
        receivedAt: Long,
    ): MmsMessage? =
        try {
            val headers = Headers()
            WspReader(pdu).readHeaders(headers)
            headers.toMessage(receivedAt)
        } catch (malformed: MalformedPduException) {
            // The byte count only: never a field, never a part of the body.
            TelephonyLog.warn(TelephonyLog.RX, "unreadable MMS message (${pdu.size} bytes)", malformed)
            null
        }

    /**
     * Reads header after header until the body, which `Content-Type` announces
     * and which ends the headers by definition.
     *
     * `X-Mms-Message-Type` is read as a plain octet and not as a short integer,
     * because 0x84 *is* retrieve-conf: the high bit is part of the assigned
     * number rather than a marker in front of it.
     */
    private fun WspReader.readHeaders(headers: Headers) {
        while (hasMore && headers.body == null) {
            when (val field = readUint8()) {
                FIELD_MESSAGE_TYPE -> headers.isRetrieveConf = readUint8() == TYPE_RETRIEVE_CONF
                FIELD_TRANSACTION_ID -> headers.transactionId = readTextString()
                FIELD_MESSAGE_ID -> headers.messageId = readTextString()
                FIELD_FROM -> headers.from = readFrom()
                FIELD_TO -> headers.to += readEncodedStringValue().withoutAddressType()
                FIELD_SUBJECT -> headers.subject = readEncodedStringValue()
                FIELD_DATE -> headers.sentAt = readLongInteger() * MILLIS_PER_SECOND
                FIELD_CONTENT_TYPE -> headers.body = readBody()
                else -> skipUnknownHeader(field)
            }
        }
    }

    /**
     * A field code has its high bit set. Anything else is an application
     * header -- a name in words, then its value -- which no version of this
     * app reads. Same as `MmsNotificationParser`, deliberately.
     */
    private fun WspReader.skipUnknownHeader(field: Int) {
        if (field and HIGH_BIT == 0) readTextString()
        skipValue()
    }

    /**
     * The body: a multipart, or -- where a gateway sends a bare photo with no
     * wrapper around it -- a single part running to the end of the PDU.
     */
    private fun WspReader.readBody(): Body {
        val contentType = readContentType()
        val parts =
            if (contentType.isMultipart) {
                readMultipart()
            } else {
                listOf(partFrom(contentType, PartHeaders(), readBytes(size - position)))
            }
        return Body(contentType.type, parts)
    }

    /**
     * Entry count, then per entry the length of its headers, the length of its
     * data, the headers, the data. The two lengths are what makes a damaged
     * body detectable rather than silently misread.
     */
    private fun WspReader.readMultipart(): List<MmsPart> {
        val count = readUintvar()
        return (0 until count).map {
            val headersLength = readUintvar().toInt()
            val dataLength = readUintvar().toInt()
            val headersEnd = position + headersLength
            val contentType = readContentType()
            val headers = readPartHeaders(headersEnd)
            partFrom(contentType, headers, readBytes(dataLength))
        }
    }

    /**
     * The part's remaining headers, up to the declared end of them.
     *
     * A header this cannot read costs the message that header and nothing
     * more: the declared length, not where reading stopped, says where the
     * part's data begins.
     */
    private fun WspReader.readPartHeaders(end: Int): PartHeaders {
        val headers = PartHeaders()
        try {
            while (position < end) {
                readOnePartHeader(headers)
            }
        } catch (malformed: MalformedPduException) {
            TelephonyLog.warn(TelephonyLog.RX, "unreadable MMS part header", malformed)
        }
        seekTo(end)
        return headers
    }

    /**
     * `Content-Location` and `Content-ID` by their assigned numbers,
     * `Content-Transfer-Encoding` spelt out as an application header, and
     * anything else stepped over by its shape.
     */
    private fun WspReader.readOnePartHeader(headers: PartHeaders) {
        if (peek() and HIGH_BIT == 0) {
            // An application header: its name spelt out, then its value.
            val name = readTextString()
            val value = readTextString()
            if (name.equals(CONTENT_TRANSFER_ENCODING, ignoreCase = true)) headers.transferEncoding = value
            return
        }
        when (readUint8()) {
            PART_CONTENT_LOCATION -> headers.location = readTextString()
            PART_CONTENT_ID -> headers.contentId = readTextString()
            else -> skipValue()
        }
    }

    private fun partFrom(
        contentType: WspContentType,
        headers: PartHeaders,
        raw: ByteArray,
    ): MmsPart {
        val data = raw.withTransferEncodingUndone(headers.transferEncoding)
        return MmsPart(
            contentType = contentType.type,
            name = headers.location ?: contentType.name,
            contentId = headers.contentId,
            text = if (contentType.isText) data.asText(contentType.charset) else null,
            data = data,
        )
    }

    /** From: a token saying whether an address follows, and then the address. */
    private fun WspReader.readFrom(): String? {
        // The length first: `position` would be read before the call that moves it.
        val length = readValueLength().toInt()
        val end = position + length
        val address = if (readUint8() == FROM_ADDRESS_PRESENT) readEncodedStringValue() else null
        seekTo(end)
        return address?.withoutAddressType()
    }

    /** `+919876500000/TYPE=PLMN` is how the spec writes a phone number. */
    private fun String.withoutAddressType(): String = substringBefore("/TYPE=")

    private val WspContentType.isMultipart: Boolean
        get() = type.startsWith("multipart/") || type.startsWith("application/vnd.wap.multipart")

    private val WspContentType.isText: Boolean
        get() = type.startsWith("text/") || type == SMIL

    /** What a retrieve-conf's headers add up to, before deciding they are enough. */
    private class Headers {
        var isRetrieveConf: Boolean = false
        var transactionId: String? = null
        var messageId: String? = null
        var from: String? = null
        val to: MutableList<String> = mutableListOf()
        var subject: String? = null
        var sentAt: Long? = null
        var body: Body? = null

        /**
         * `null` unless these really are a message's headers. A PDU of another
         * type, or one whose headers stop before `Content-Type` and so carry no
         * body, is not one this app can store.
         */
        fun toMessage(receivedAt: Long): MmsMessage? =
            body?.takeIf { isRetrieveConf }?.let { read ->
                MmsMessage(
                    transactionId = transactionId,
                    messageId = messageId,
                    from = from,
                    to = to.toList(),
                    subject = subject,
                    sentAt = sentAt ?: receivedAt,
                    contentType = read.contentType,
                    parts = read.parts,
                )
            }
    }

    /**
     * The body and the `Content-Type` that frames it.
     *
     * One object because they arrive together and neither is meaningful
     * without the other: `Content-Type` is the last header by spec, so reading
     * it *is* reaching the body. Kept apart from [Headers]'s own fields so
     * there is no state in which a message has parts and no type.
     */
    private class Body(
        val contentType: String,
        val parts: List<MmsPart>,
    )

    /** The part headers this app reads; the rest are stepped over. */
    private class PartHeaders(
        var location: String? = null,
        var contentId: String? = null,
        var transferEncoding: String? = null,
    )

    private const val FIELD_CONTENT_TYPE = 0x84
    private const val FIELD_DATE = 0x85
    private const val FIELD_FROM = 0x89
    private const val FIELD_MESSAGE_ID = 0x8B
    private const val FIELD_MESSAGE_TYPE = 0x8C
    private const val FIELD_SUBJECT = 0x96
    private const val FIELD_TO = 0x97
    private const val FIELD_TRANSACTION_ID = 0x98

    private const val TYPE_RETRIEVE_CONF = 0x84
    private const val FROM_ADDRESS_PRESENT = 0x80

    private const val PART_CONTENT_LOCATION = 0x8E
    private const val PART_CONTENT_ID = 0xC0
    private const val CONTENT_TRANSFER_ENCODING = "Content-Transfer-Encoding"
    private const val SMIL = "application/smil"

    private const val HIGH_BIT = 0x80
    private const val MILLIS_PER_SECOND = 1000L
}

/**
 * Undo the transfer encoding a gateway applied. Phones send their parts raw;
 * gateways that re-encode a text part use one of these two, and without
 * undoing them the text shows as the encoding itself.
 */
private fun ByteArray.withTransferEncodingUndone(transferEncoding: String?): ByteArray =
    when (transferEncoding?.lowercase()?.trim()) {
        "base64" -> runCatching { Base64.getMimeDecoder().decode(this) }.getOrDefault(this)
        "quoted-printable" -> fromQuotedPrintable()
        else -> this
    }

/** `=C3=A9` for a byte, and `=` before a line ending for nothing at all. */
private fun ByteArray.fromQuotedPrintable(): ByteArray {
    val out = ArrayList<Byte>(size)
    var index = 0
    while (index < size) {
        val byte = this[index]
        val escaped = index + 2 < size && byte == '='.code.toByte()
        val decoded = if (escaped) String(this, index + 1, 2, Charsets.ISO_8859_1).toIntOrNull(HEX) else null
        when {
            decoded != null -> {
                out += decoded.toByte()
                index += ESCAPE_LENGTH
            }

            escaped && this[index + 1] == '\r'.code.toByte() -> {
                index += ESCAPE_LENGTH
            }

            escaped && this[index + 1] == '\n'.code.toByte() -> {
                index += SOFT_BREAK_LENGTH
            }

            else -> {
                out += byte
                index++
            }
        }
    }
    return out.toByteArray()
}

private fun ByteArray.asText(charset: Long?): String =
    String(this, charset?.let { charsetForMib(it) } ?: Charsets.UTF_8)

private const val HEX = 16

/** `=` and the two hex digits after it, or `=` and a CRLF. */
private const val ESCAPE_LENGTH = 3

/** `=` and a bare LF. */
private const val SOFT_BREAK_LENGTH = 2
