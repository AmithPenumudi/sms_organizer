package app.smsorganizer.core.telephony

import com.google.common.truth.Truth.assertThat
import org.junit.Test

/**
 * Reading the `M-Notification.ind` a carrier pushes when an MMS is waiting
 * (docs/04 §2, step 1.5c).
 *
 * This is the one piece of the MMS path with no Android in it: bytes in, a
 * value out. It is also the piece most likely to meet something unexpected on a
 * real network, so the cases below are mostly about what a carrier might send
 * that this app has never seen -- an unknown header, a missing size, a subject
 * in UTF-8 -- rather than about the happy path.
 *
 * Every PDU here is built by `MmsPdu`, not captured from a phone: a capture is
 * somebody's real message (CLAUDE.md).
 */
class MmsNotificationParserTest {
    @Test
    fun `a notification gives up the address the message can be fetched from`() {
        val notification = parse(MmsPdu.notification())

        assertThat(notification?.contentLocation).isEqualTo("http://mmsc.example.in/fetch?id=5Cprdz")
    }

    @Test
    fun `a notification gives up its transaction id`() {
        val notification = parse(MmsPdu.notification(transactionId = "NOK5CprdzLbQ"))

        assertThat(notification?.transactionId).isEqualTo("NOK5CprdzLbQ")
    }

    /** The sender, which is what a notification is shown to the user as. */
    @Test
    fun `the sender is read without the address type the spec appends`() {
        val notification = parse(MmsPdu.notification(from = "+919876500000/TYPE=PLMN"))

        assertThat(notification?.from).isEqualTo("+919876500000")
    }

    @Test
    fun `an email sender is left alone`() {
        val notification = parse(MmsPdu.notification(from = "someone@example.com"))

        assertThat(notification?.from).isEqualTo("someone@example.com")
    }

    @Test
    fun `a subject is read`() {
        val notification = parse(MmsPdu.notification(subject = "Holiday photos"))

        assertThat(notification?.subject).isEqualTo("Holiday photos")
    }

    /** Anything but ASCII -- a Hindi subject, an emoji -- arrives this way. */
    @Test
    fun `a subject that names its character set is decoded with it`() {
        val notification =
            parse(
                MmsPdu.notification(subject = "नमस्ते", subjectCharset = MmsPdu.CHARSET_UTF_8),
            )

        assertThat(notification?.subject).isEqualTo("नमस्ते")
    }

    @Test
    fun `the size of the waiting message is read`() {
        val notification = parse(MmsPdu.notification(sizeBytes = 307_200))

        assertThat(notification?.sizeBytes).isEqualTo(307_200)
    }

    /**
     * A relative expiry is a span from the moment the notification arrived, and
     * only the receiver knows that moment -- so it is passed in rather than
     * read from a clock, and the parser does the arithmetic once.
     */
    @Test
    fun `an expiry counted from now becomes a moment`() {
        val notification =
            parse(MmsPdu.notification(expiry = MmsPdu.Expiry.Relative(3_600)), receivedAt = RECEIVED_AT)

        assertThat(notification?.expiresAt).isEqualTo(RECEIVED_AT + 3_600_000)
    }

    @Test
    fun `an expiry given as a moment is taken as one`() {
        val notification =
            parse(MmsPdu.notification(expiry = MmsPdu.Expiry.Absolute(1_796_500_000)), receivedAt = RECEIVED_AT)

        assertThat(notification?.expiresAt).isEqualTo(1_796_500_000_000)
    }

    @Test
    fun `a notification with no expiry in it has none`() {
        val notification = parse(MmsPdu.notification(expiry = null))

        assertThat(notification?.expiresAt).isNull()
    }

    /**
     * The spec fixes the order of the first three fields and lets the rest come
     * in any order, so the parser reads a map of what it found rather than a
     * sequence it expects.
     */
    @Test
    fun `the optional fields may arrive in any order`() {
        val reordered =
            MmsPdu.notification(from = null, subject = null, sizeBytes = null, expiry = null) +
                MmsPdu
                    .notification(transactionId = null, version = null, contentLocation = null)
                    .drop(2)
                    .toByteArray()

        val notification = parse(reordered)

        assertThat(notification?.from).isEqualTo("+919876500000")
        assertThat(notification?.sizeBytes).isEqualTo(32_768)
    }

    /**
     * Carriers add headers, and a newer MMS version has fields this app has
     * never heard of. Skipping one means knowing how long its value is, which
     * is decided by the byte it starts with -- the three cases below.
     */
    @Test
    fun `a header this app does not know, carrying a number, is stepped over`() {
        val notification = parse(MmsPdu.notification(trailing = MmsPdu.unknownShortHeader()))

        assertThat(notification?.contentLocation).isNotEmpty()
    }

    @Test
    fun `a header this app does not know, carrying text, is stepped over`() {
        val notification = parse(MmsPdu.notification(trailing = MmsPdu.unknownTextHeader()))

        assertThat(notification?.contentLocation).isNotEmpty()
    }

    @Test
    fun `a header this app does not know, carrying a counted run of bytes, is stepped over`() {
        val notification = parse(MmsPdu.notification(trailing = MmsPdu.unknownLengthPrefixedHeader()))

        assertThat(notification?.contentLocation).isNotEmpty()
    }

    @Test
    fun `a header named in words rather than numbered is stepped over`() {
        val notification = parse(MmsPdu.notification(trailing = MmsPdu.unknownApplicationHeader()))

        assertThat(notification?.contentLocation).isNotEmpty()
    }

    @Test
    fun `a header named in words whose value is not text does not swallow the next field`() {
        // Not what the spec says an application header carries, but a parser
        // that reads the name as a value would step into the field after it.
        val notification =
            parse(MmsPdu.notification(leading = MmsPdu.unknownApplicationHeader(numericValue = true)))

        assertThat(notification?.contentLocation).isNotEmpty()
        assertThat(notification?.transactionId).isNotEmpty()
    }

    @Test
    fun `a value declared longer than what it carries does not shift the fields after it`() {
        val notification =
            parse(
                MmsPdu.notification(
                    subject = "Trip photos",
                    subjectCharset = MmsPdu.CHARSET_UTF_8,
                    padValues = true,
                ),
            )

        assertThat(notification?.from).isEqualTo("+919876500000")
        assertThat(notification?.subject).isEqualTo("Trip photos")
        assertThat(notification?.expiresAt).isEqualTo(RECEIVED_AT + ONE_DAY_MILLIS)
        assertThat(notification?.contentLocation).isNotEmpty()
    }

    @Test
    fun `a message class named in words is read`() {
        val classes =
            listOf(
                "advertisement" to MmsNotification.CLASS_ADVERTISEMENT,
                "informational" to MmsNotification.CLASS_INFORMATIONAL,
                "auto" to MmsNotification.CLASS_AUTO,
                "personal" to MmsNotification.CLASS_PERSONAL,
                "something-new" to MmsNotification.CLASS_PERSONAL,
            )

        classes.forEach { (name, expected) ->
            val notification = parse(MmsPdu.notification(messageClass = null, messageClassName = name))

            assertThat(notification?.messageClass).isEqualTo(expected)
        }
    }

    /** An unknown header *before* the fields we want is the harder case. */
    @Test
    fun `an unknown header does not swallow the fields after it`() {
        val pdu =
            MmsPdu.notification(contentLocation = null, trailing = MmsPdu.unknownTextHeader()) +
                MmsPdu
                    .notification(
                        transactionId = null,
                        version = null,
                        from = null,
                        messageClass = null,
                        sizeBytes = null,
                        expiry = null,
                    ).drop(2)
                    .toByteArray()

        assertThat(parse(pdu)?.contentLocation).isEqualTo("http://mmsc.example.in/fetch?id=5Cprdz")
    }

    @Test
    fun `a delivery report is not a notification`() {
        assertThat(parse(MmsPdu.notification(messageType = MmsPdu.TYPE_DELIVERY_IND))).isNull()
    }

    /**
     * Without somewhere to fetch from there is nothing this app can do with the
     * message, so a notification missing it is not one.
     */
    @Test
    fun `a notification with nowhere to fetch from is refused`() {
        assertThat(parse(MmsPdu.notification(contentLocation = null))).isNull()
    }

    @Test
    fun `a notification with no transaction id is refused`() {
        assertThat(parse(MmsPdu.notification(transactionId = null))).isNull()
    }

    /** A truncated PDU is a bad broadcast, not a crash in a receiver. */
    @Test
    fun `a PDU that stops in the middle is refused rather than thrown`() {
        val whole = MmsPdu.notification()

        for (length in 1 until whole.size) {
            assertThat(runCatching { parse(whole.copyOf(length)) }.isSuccess).isTrue()
        }
    }

    @Test
    fun `an empty broadcast is refused`() {
        assertThat(parse(ByteArray(0))).isNull()
    }

    /**
     * Not every MMS is a picture from a friend: the spec's "auto" class is how
     * a carrier pushes its own messages, and a phone is told not to notify for
     * them. Read now so that 1.5c-ii can act on it.
     */
    @Test
    fun `the message class is read`() {
        val notification = parse(MmsPdu.notification(messageClass = MmsNotification.CLASS_AUTO))

        assertThat(notification?.isAutomatic).isTrue()
    }

    @Test
    fun `a personal message is not automatic`() {
        val notification = parse(MmsPdu.notification(messageClass = MmsNotification.CLASS_PERSONAL))

        assertThat(notification?.isAutomatic).isFalse()
    }

    private fun parse(
        pdu: ByteArray,
        receivedAt: Long = RECEIVED_AT,
    ) = MmsNotificationParser.parse(pdu, receivedAt)

    private companion object {
        /** 5 December 2026, 17:00 UTC. */
        const val RECEIVED_AT = 1_796_490_000_000L

        /** The default expiry [MmsPdu.notification] writes, in milliseconds. */
        const val ONE_DAY_MILLIS = 86_400_000L
    }
}
