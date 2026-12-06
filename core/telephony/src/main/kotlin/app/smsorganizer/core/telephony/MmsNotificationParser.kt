package app.smsorganizer.core.telephony

/**
 * Turns the bytes of a WAP push into an [MmsNotification], or into nothing.
 *
 * The PDU is a run of `field-code value` pairs. Three of them are fixed in
 * order by the spec and the rest may arrive in any, so this reads whatever it
 * finds and decides at the end whether it has enough -- rather than walking a
 * sequence it expects and failing on the first carrier that reorders one.
 *
 * **Nothing in here is logged.** A notification carries the sender and the
 * subject of a message (CLAUDE.md), so a PDU this app cannot read is reported
 * by its length and the field it stopped at, and never by its contents.
 */
internal object MmsNotificationParser {
    /**
     * @param receivedAt when the broadcast arrived, used to resolve a relative
     *   expiry. Passed in rather than read from a clock so that a test can say
     *   what "now" is.
     * @return the notification, or null when these bytes are not one this app
     *   can act on: a different kind of MMS PDU, a truncated broadcast, or one
     *   with no address to fetch from.
     */
    fun parse(
        pdu: ByteArray,
        receivedAt: Long,
    ): MmsNotification? =
        try {
            read(WspReader(pdu), receivedAt)
        } catch (malformed: MalformedPduException) {
            TelephonyLog.warn(TelephonyLog.RX, "unreadable MMS notification (${pdu.size} bytes)", malformed)
            null
        }

    /**
     * The message type is one of a list of assigned octets, not a
     * short-integer: 0x82 *is* notification-ind, rather than 0x80 marking a
     * value of 2. The same goes for the message class, and not for the MMS
     * version, which really is a short-integer -- which is what makes the
     * mistake easy to make.
     */
    private fun read(
        reader: WspReader,
        receivedAt: Long,
    ): MmsNotification? {
        var contentLocation: String? = null
        var transactionId: String? = null
        var from: String? = null
        var subject: String? = null
        var sizeBytes = 0L
        var expiresAt: Long? = null
        var messageClass = MmsNotification.CLASS_PERSONAL
        var isNotification = false

        while (reader.hasMore) {
            when (val field = reader.readUint8()) {
                FIELD_MESSAGE_TYPE -> isNotification = reader.readUint8() == TYPE_NOTIFICATION_IND
                FIELD_TRANSACTION_ID -> transactionId = reader.readTextString()
                FIELD_CONTENT_LOCATION -> contentLocation = reader.readTextString()
                FIELD_FROM -> from = reader.readFrom()
                FIELD_SUBJECT -> subject = reader.readEncodedStringValue()
                FIELD_MESSAGE_SIZE -> sizeBytes = reader.readIntegerValue()
                FIELD_EXPIRY -> expiresAt = reader.readExpiry(receivedAt)
                FIELD_MESSAGE_CLASS -> messageClass = reader.readMessageClass()
                else -> reader.skipUnknownHeader(field)
            }
        }

        // A notification with nowhere to fetch from, or with no transaction to
        // quote back, is one this app can do nothing with.
        return notificationOrNull(
            isNotification = isNotification,
            contentLocation = contentLocation,
            transactionId = transactionId,
            from = from,
            subject = subject,
            sizeBytes = sizeBytes,
            expiresAt = expiresAt,
            messageClass = messageClass,
        )
    }

    @Suppress("LongParameterList")
    private fun notificationOrNull(
        isNotification: Boolean,
        contentLocation: String?,
        transactionId: String?,
        from: String?,
        subject: String?,
        sizeBytes: Long,
        expiresAt: Long?,
        messageClass: Int,
    ): MmsNotification? =
        if (!isNotification || contentLocation == null || transactionId == null) {
            null
        } else {
            MmsNotification(
                contentLocation = contentLocation,
                transactionId = transactionId,
                from = from,
                subject = subject,
                sizeBytes = sizeBytes,
                expiresAt = expiresAt,
                messageClass = messageClass,
            )
        }

    /**
     * A field code has its high bit set. Anything else is an application
     * header -- a name in words, then its value -- which no version of this
     * app reads. Same as `MmsMessageParser`, deliberately.
     */
    private fun WspReader.skipUnknownHeader(field: Int) {
        if (field and HIGH_BIT == 0) readTextString()
        skipValue()
    }

    /**
     * From = length, then either the address or the token saying there is none.
     *
     * The address carries the kind of address it is -- `+919876500000/TYPE=PLMN`
     * -- which is the spec's way of telling a phone number from an email
     * address. The provider stores the bare address, and so does this
     * (`TelephonyMmsDataSource` reads the same column back).
     */
    private fun WspReader.readFrom(): String? {
        val length = readValueLength().toInt()
        val end = position + length
        val address =
            if (readUint8() == ADDRESS_PRESENT_TOKEN) {
                readEncodedStringValue().substringBefore(ADDRESS_TYPE)
            } else {
                null
            }
        skip(end - position)
        return address
    }

    /**
     * Expiry = length, then a token saying whether what follows is a moment or
     * a span, then the seconds.
     */
    private fun WspReader.readExpiry(receivedAt: Long): Long? {
        val length = readValueLength().toInt()
        val end = position + length
        val token = readUint8()
        val seconds = readIntegerValue()
        skip(end - position)
        return when (token) {
            EXPIRY_ABSOLUTE -> seconds * MILLIS_PER_SECOND
            EXPIRY_RELATIVE -> receivedAt + seconds * MILLIS_PER_SECOND
            else -> null
        }
    }

    /**
     * Message-class = a known class as a short integer, or a word. The words
     * are the same four names, and a phone that cannot match one treats the
     * message as personal, which is the class that gets shown to the user.
     */
    private fun WspReader.readMessageClass(): Int =
        if (peek() and HIGH_BIT != 0) {
            readUint8()
        } else {
            when (readTextString().lowercase()) {
                "advertisement" -> MmsNotification.CLASS_ADVERTISEMENT
                "informational" -> MmsNotification.CLASS_INFORMATIONAL
                "auto" -> MmsNotification.CLASS_AUTO
                else -> MmsNotification.CLASS_PERSONAL
            }
        }

    private const val HIGH_BIT = 0x80

    private const val FIELD_CONTENT_LOCATION = 0x83
    private const val FIELD_EXPIRY = 0x88
    private const val FIELD_FROM = 0x89
    private const val FIELD_MESSAGE_CLASS = 0x8A
    private const val FIELD_MESSAGE_TYPE = 0x8C
    private const val FIELD_MESSAGE_SIZE = 0x8E
    private const val FIELD_SUBJECT = 0x96
    private const val FIELD_TRANSACTION_ID = 0x98

    private const val TYPE_NOTIFICATION_IND = 0x82

    private const val ADDRESS_PRESENT_TOKEN = 0x80
    private const val ADDRESS_TYPE = "/TYPE="

    private const val EXPIRY_ABSOLUTE = 0x80
    private const val EXPIRY_RELATIVE = 0x81

    private const val MILLIS_PER_SECOND = 1_000L
}
