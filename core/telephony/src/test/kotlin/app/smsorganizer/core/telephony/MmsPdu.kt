package app.smsorganizer.core.telephony

import java.io.ByteArrayOutputStream

/**
 * Builds the MMS PDUs the tests parse, byte by byte.
 *
 * The encoding is WSP's, not GSM's: an MMS notification arrives as a WAP push
 * whose body is a sequence of `field-code value` pairs, where how long a value
 * is depends on how it starts (`WspReader`). Reference: OMA-TS-MMS_ENC-V1_3
 * §7.3 for the fields, WAP-230-WSP §8.4.2.1 for the primitives.
 *
 * Written out here rather than captured from a phone, because a captured PDU is
 * somebody's real message (CLAUDE.md) and because a builder can produce the
 * shapes a capture never would -- the carrier that omits the size, the subject
 * in UTF-8, the header this app has never heard of.
 */
internal object MmsPdu {
    const val FIELD_MESSAGE_TYPE = 0x8C
    const val FIELD_TRANSACTION_ID = 0x98
    const val FIELD_MMS_VERSION = 0x8D
    const val FIELD_FROM = 0x89
    const val FIELD_SUBJECT = 0x96
    const val FIELD_MESSAGE_CLASS = 0x8A
    const val FIELD_MESSAGE_SIZE = 0x8E
    const val FIELD_EXPIRY = 0x88
    const val FIELD_CONTENT_LOCATION = 0x83
    const val FIELD_CONTENT_TYPE = 0x84
    const val FIELD_DATE = 0x85
    const val FIELD_MESSAGE_ID = 0x8B
    const val FIELD_TO = 0x97

    const val TYPE_NOTIFICATION_IND = 0x82
    const val TYPE_RETRIEVE_CONF = 0x84
    const val TYPE_DELIVERY_IND = 0x86

    /** WSP's numbers for the content types a phone-built MMS uses. */
    const val CT_TEXT_PLAIN = 0x03
    const val CT_IMAGE_JPEG = 0x1E
    const val CT_MULTIPART_RELATED = 0x33
    const val CT_MULTIPART_MIXED = 0x0C

    const val PARAM_CHARSET = 0x81
    const val PARAM_NAME = 0x85

    /** MMS 1.2, which is what an Indian network sends in practice. */
    const val VERSION_1_2 = 0x92

    const val CHARSET_UTF_8 = 106
    const val CHARSET_ISO_8859_1 = 4

    /** What the expiry header says: a moment, or a span from now. */
    sealed interface Expiry {
        data class Absolute(
            val epochSeconds: Long,
        ) : Expiry

        data class Relative(
            val seconds: Long,
        ) : Expiry
    }

    /**
     * An `M-Notification.ind`: what the carrier pushes to say a message is
     * waiting, and the only thing the phone has before it downloads one.
     *
     * Every parameter is nullable where the field is optional in the spec, so a
     * test can build the PDU a particular carrier really sends.
     */
    @Suppress("LongParameterList")
    fun notification(
        transactionId: String? = "NOK5CprdzLbQ",
        contentLocation: String? = "http://mmsc.example.in/fetch?id=5Cprdz",
        from: String? = "+919876500000/TYPE=PLMN",
        subject: String? = null,
        subjectCharset: Int? = null,
        sizeBytes: Long? = 32_768,
        expiry: Expiry? = Expiry.Relative(ONE_DAY_SECONDS),
        messageClass: Int? = 0x80,
        messageClassName: String? = null,
        messageType: Int = TYPE_NOTIFICATION_IND,
        version: Int? = VERSION_1_2,
        trailing: ByteArray = ByteArray(0),
        leading: ByteArray = ByteArray(0),
        /**
         * Declares each value longer than what it carries, so that a parser
         * that reads on from where a value happened to end loses the fields
         * after it.
         */
        padValues: Boolean = false,
    ): ByteArray =
        build {
            // The spec fixes the first three and leaves the rest in any order,
            // which is why the parser may not assume one.
            field(FIELD_MESSAGE_TYPE)
            shortInteger(messageType)
            raw(leading)
            transactionId?.let {
                field(FIELD_TRANSACTION_ID)
                textString(it)
            }
            version?.let {
                field(FIELD_MMS_VERSION)
                shortInteger(it)
            }
            val padding = if (padValues) 3 else 0
            from?.let {
                field(FIELD_FROM)
                fromAddress(it, padding)
            }
            subject?.let {
                field(FIELD_SUBJECT)
                encodedString(it, subjectCharset, padding)
            }
            // The class is either a number or the same name spelt out.
            if (messageClassName != null) {
                field(FIELD_MESSAGE_CLASS)
                textString(messageClassName)
            } else {
                messageClass?.let {
                    field(FIELD_MESSAGE_CLASS)
                    shortInteger(it)
                }
            }
            sizeBytes?.let {
                field(FIELD_MESSAGE_SIZE)
                longInteger(it)
            }
            expiry?.let {
                field(FIELD_EXPIRY)
                expiry(it, padding)
            }
            contentLocation?.let {
                field(FIELD_CONTENT_LOCATION)
                textString(it)
            }
            raw(trailing)
        }

    /**
     * One part of a downloaded message: its type, its name, and its bytes.
     *
     * @param transferEncoding `null` for bytes as they are, or `base64` or
     *   `quoted-printable` -- both of which a gateway may use for text.
     */
    data class Part(
        val contentType: Int? = CT_TEXT_PLAIN,
        val contentTypeText: String? = null,
        val name: String? = null,
        /** `Content-Location`: the name AOSP's provider keeps in its `cl` column. */
        val location: String? = null,
        val contentId: String? = null,
        val charset: Int? = null,
        val transferEncoding: String? = null,
        /** Adds a part header this app does not know, to be stepped over. */
        val unknownHeader: Boolean = false,
        /** Adds a named header whose value is not the text-string the spec requires. */
        val oddHeader: Boolean = false,
        /** Replaces the part's content-type block, to encode a damaged one. */
        val rawTypeBlock: ByteArray? = null,
        /**
         * Writes the type with no length in front of it -- constrained-media,
         * which is how a phone usually encodes a part with no parameters.
         */
        val bareContentType: Boolean = false,
        val data: ByteArray = ByteArray(0),
    ) {
        /** Only here because the class holds a `ByteArray`; nothing compares parts. */
        override fun equals(other: Any?) = this === other

        override fun hashCode() = System.identityHashCode(this)
    }

    /**
     * An `M-Retrieve.conf`: the message itself, as it comes back from the
     * fetch. Its headers end at Content-Type, which the spec puts last so that
     * what follows is the body and nothing else.
     */
    @Suppress("LongParameterList")
    fun retrieveConf(
        transactionId: String? = "NOK5CprdzLbQ",
        messageId: String? = "<5Cprdz@mmsc.example.in>",
        from: String? = "+919876500000/TYPE=PLMN",
        to: List<String> = listOf("+919876511111/TYPE=PLMN"),
        subject: String? = null,
        subjectCharset: Int? = null,
        sentAtSeconds: Long? = 1_796_489_000,
        messageType: Int = TYPE_RETRIEVE_CONF,
        version: Int? = VERSION_1_2,
        parts: List<Part> = listOf(Part(data = "see you at 7".toByteArray())),
        multipartType: Int? = CT_MULTIPART_RELATED,
        body: ByteArray? = null,
        reverseHeaders: Boolean = false,
        /** Headers written before Content-Type, as they came off the wire. */
        trailing: ByteArray = ByteArray(0),
        /** Replaces the message's own content-type block, to encode a damaged one. */
        rawContentType: ByteArray? = null,
        /** Drops Content-Type, and with it the body: the headers just stop. */
        withContentType: Boolean = true,
    ): ByteArray {
        val headers =
            retrieveConfHeaders(transactionId, version, messageId, sentAtSeconds, from, to, subject, subjectCharset)
        return build {
            field(FIELD_MESSAGE_TYPE)
            write(messageType)
            (if (reverseHeaders) headers.reversed() else headers).forEach { it() }
            raw(trailing)
            if (withContentType) {
                // Content-Type is the last header: everything after it is body.
                field(FIELD_CONTENT_TYPE)
                rawContentType?.let { raw(it) } ?: multipartType?.let { multipartContentType(it) }
                raw(body ?: multipartBody(parts))
            }
        }
    }

    /** Each optional header as a write of its own, so a test can reorder them. */
    @Suppress("LongParameterList")
    private fun retrieveConfHeaders(
        transactionId: String?,
        version: Int?,
        messageId: String?,
        sentAtSeconds: Long?,
        from: String?,
        to: List<String>,
        subject: String?,
        subjectCharset: Int?,
    ): List<Writer.() -> Unit> =
        buildList {
            transactionId?.let {
                add {
                    field(FIELD_TRANSACTION_ID)
                    textString(it)
                }
            }
            version?.let {
                add {
                    field(FIELD_MMS_VERSION)
                    shortInteger(it)
                }
            }
            messageId?.let {
                add {
                    field(FIELD_MESSAGE_ID)
                    textString(it)
                }
            }
            sentAtSeconds?.let {
                add {
                    field(FIELD_DATE)
                    longInteger(it)
                }
            }
            from?.let {
                add {
                    field(FIELD_FROM)
                    fromAddress(it)
                }
            }
            to.forEach { recipient ->
                add {
                    field(FIELD_TO)
                    encodedString(recipient, null)
                }
            }
            subject?.let {
                add {
                    field(FIELD_SUBJECT)
                    encodedString(it, subjectCharset)
                }
            }
        }

    /** The body on its own, for a test that wants to damage it. */
    fun multipartBody(parts: List<Part>): ByteArray =
        build {
            uintvar(parts.size.toLong())
            parts.forEach { part ->
                val headers = build { partHeaders(part) }
                uintvar(headers.size.toLong())
                uintvar(part.data.size.toLong())
                raw(headers)
                raw(part.data)
            }
        }

    /** A header this app has never heard of, carrying a short integer. */
    fun unknownShortHeader(field: Int = 0xA7): ByteArray =
        build {
            field(field)
            shortInteger(0x81)
        }

    /** The same, carrying text -- the other shape an unknown value takes. */
    fun unknownTextHeader(field: Int = 0xA8): ByteArray =
        build {
            field(field)
            textString("whatever")
        }

    /**
     * A header named in words rather than numbered: legal WSP
     * (WAP-230-WSP §8.4.2.6, Application-header) and sent by some gateways.
     */
    fun unknownApplicationHeader(numericValue: Boolean = false): ByteArray =
        build {
            textString("X-Carrier-Note")
            if (numericValue) shortInteger(0x81) else textString("whatever")
        }

    /** And the third: a counted run of bytes. */
    fun unknownLengthPrefixedHeader(field: Int = 0xA9): ByteArray =
        build {
            field(field)
            write(0x03)
            raw(byteArrayOf(0x01, 0x02, 0x03))
        }

    private const val ONE_DAY_SECONDS = 86_400L

    private fun build(block: Writer.() -> Unit): ByteArray = Writer().apply(block).bytes()

    /** The WSP primitives, one method each (WAP-230-WSP §8.4.2.1). */
    class Writer {
        private val out = ByteArrayOutputStream()

        fun bytes(): ByteArray = out.toByteArray()

        fun write(byte: Int) = out.write(byte and 0xFF)

        fun raw(bytes: ByteArray) = out.write(bytes, 0, bytes.size)

        /** A well-known field code: an octet with the high bit set. */
        fun field(code: Int) = write(code)

        /** Short-integer: the value in seven bits, high bit set to mark it. */
        fun shortInteger(value: Int) = write(value or 0x80)

        /** Long-integer: how many octets, then that many, most significant first. */
        fun longInteger(value: Long) {
            val octets = value.toOctets()
            write(octets.size)
            raw(octets)
        }

        /** Text-string: NUL-terminated, quoted with 0x7F if it starts high. */
        fun textString(value: String) {
            val bytes = value.toByteArray(Charsets.US_ASCII)
            if (bytes.isNotEmpty() && (bytes[0].toInt() and 0x80) != 0) write(QUOTE)
            raw(bytes)
            write(0)
        }

        /**
         * Encoded-string-value: a bare text-string, or -- when the sender said
         * which character set it used -- a length, that character set, and then
         * the text.
         */
        fun encodedString(
            value: String,
            charset: Int?,
            padding: Int = 0,
        ) {
            if (charset == null) {
                textString(value)
                return
            }
            val text = value.toByteArray(Charsets.UTF_8)
            // The length counts the charset octet and the terminating NUL.
            write(text.size + 2 + padding)
            shortInteger(charset)
            raw(text)
            write(0)
            repeat(padding) { write(0xFF) }
        }

        /**
         * From: a length, then either the address or the token that says the
         * sending phone left it to the network to fill in.
         */
        fun fromAddress(
            value: String,
            padding: Int = 0,
        ) {
            val text = value.toByteArray(Charsets.US_ASCII)
            write(text.size + 2 + padding)
            write(ADDRESS_PRESENT_TOKEN)
            raw(text)
            write(0)
            repeat(padding) { write(0xFF) }
        }

        /** The token on its own, for a message with no sender in it. */
        fun insertAddressToken() {
            write(1)
            write(INSERT_ADDRESS_TOKEN)
        }

        /** Uintvar: seven bits an octet, high bit set on all but the last. */
        fun uintvar(value: Long) {
            var shift = UINTVAR_MAX_SHIFT
            while (shift > 0 && (value shr shift) == 0L) shift -= UINTVAR_BITS
            while (shift > 0) {
                write(((value shr shift) and UINTVAR_MASK.toLong()).toInt() or 0x80)
                shift -= UINTVAR_BITS
            }
            write((value and UINTVAR_MASK.toLong()).toInt())
        }

        /**
         * The message's own content type: a length, the type, and -- for a
         * multipart -- the parameters that say which part the slideshow
         * starts at. A single-part body carries the type on its own.
         */
        fun multipartContentType(wellKnownType: Int) {
            val inner =
                Writer()
                    .apply {
                        shortInteger(wellKnownType)
                        if (wellKnownType == CT_MULTIPART_RELATED) {
                            write(PARAM_TYPE)
                            textString("application/smil")
                            write(PARAM_START)
                            textString("<smil>")
                        }
                    }.bytes()
            write(inner.size)
            raw(inner)
        }

        /** One part's headers: its type, then the headers that name it. */
        fun partHeaders(part: Part) {
            partContentType(part)
            part.location?.let {
                write(FIELD_PART_CONTENT_LOCATION)
                textString(it)
            }
            part.contentId?.let {
                write(FIELD_PART_CONTENT_ID)
                textString(it)
            }
            if (part.oddHeader) {
                textString("X-Odd")
                write(ODD_HEADER_VALUE)
            }
            if (part.unknownHeader) {
                write(UNKNOWN_PART_FIELD)
                shortInteger(1)
            }
            part.transferEncoding?.let {
                // An application header: its name in text, then its value.
                textString("Content-Transfer-Encoding")
                textString(it)
            }
        }

        /** The part's content type, with or without a length in front of it. */
        private fun partContentType(part: Part) {
            if (part.bareContentType) {
                partMediaType(part)
                return
            }
            val type =
                part.rawTypeBlock ?: Writer()
                    .apply {
                        partMediaType(part)
                        partTypeParameters(part)
                    }.bytes()
            write(type.size)
            raw(type)
        }

        private fun partMediaType(part: Part) {
            part.contentTypeText?.let { textString(it) } ?: shortInteger(part.contentType ?: CT_TEXT_PLAIN)
        }

        private fun partTypeParameters(part: Part) {
            part.charset?.let {
                write(PARAM_CHARSET)
                shortInteger(it)
            }
            part.name?.let {
                write(PARAM_NAME)
                textString(it)
            }
        }

        fun expiry(
            expiry: Expiry,
            padding: Int = 0,
        ) {
            val (token, seconds) =
                when (expiry) {
                    is Expiry.Absolute -> ABSOLUTE_TOKEN to expiry.epochSeconds
                    is Expiry.Relative -> RELATIVE_TOKEN to expiry.seconds
                }
            val octets = seconds.toOctets()
            // Length covers the token, the count and the octets after it.
            write(octets.size + 2 + padding)
            write(token)
            write(octets.size)
            raw(octets)
            repeat(padding) { write(0xFF) }
        }

        private fun Long.toOctets(): ByteArray {
            if (this == 0L) return byteArrayOf(0)
            var remaining = this
            val octets = ArrayDeque<Byte>()
            while (remaining > 0) {
                octets.addFirst((remaining and 0xFF).toByte())
                remaining = remaining shr Byte.SIZE_BITS
            }
            return octets.toByteArray()
        }
    }

    private const val QUOTE = 0x7F
    private const val PARAM_TYPE = 0x89
    private const val PARAM_START = 0x8A
    private const val FIELD_PART_CONTENT_ID = 0xC0
    private const val FIELD_PART_CONTENT_LOCATION = 0x8E
    private const val UNKNOWN_PART_FIELD = 0xAE
    private const val ODD_HEADER_VALUE = 0x81
    private const val UINTVAR_BITS = 7
    private const val UINTVAR_MASK = 0x7F
    private const val UINTVAR_MAX_SHIFT = 28
    private const val ADDRESS_PRESENT_TOKEN = 0x80
    private const val INSERT_ADDRESS_TOKEN = 0x81
    private const val ABSOLUTE_TOKEN = 0x80
    private const val RELATIVE_TOKEN = 0x81
}
