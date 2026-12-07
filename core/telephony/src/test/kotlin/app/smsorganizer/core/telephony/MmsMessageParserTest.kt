package app.smsorganizer.core.telephony

import app.smsorganizer.core.telephony.MmsPdu.CT_IMAGE_JPEG
import app.smsorganizer.core.telephony.MmsPdu.CT_TEXT_PLAIN
import app.smsorganizer.core.telephony.MmsPdu.Part
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The downloaded message: an `M-Retrieve.conf`, whose headers end at
 * Content-Type and whose body is the multipart the sender composed.
 *
 * Every PDU here is built byte by byte by [MmsPdu]; none is a real message
 * (CLAUDE.md). The cases that matter are the ones a capture would not give us:
 * the gateway that base64s its text, the part named only by its Content-ID,
 * the body that claims more bytes than it carries.
 */
class MmsMessageParserTest {
    private fun parse(pdu: ByteArray) = MmsMessageParser.parse(pdu, RECEIVED_AT)

    @Test
    fun `reads the text a sender typed`() {
        val message = parse(MmsPdu.retrieveConf(parts = listOf(Part(data = "see you at 7".toByteArray()))))

        assertEquals(1, message?.parts?.size)
        assertEquals("see you at 7", message?.parts?.first()?.text)
        assertEquals("text/plain", message?.parts?.first()?.contentType)
    }

    @Test
    fun `reads the sender without the address type`() {
        val message = parse(MmsPdu.retrieveConf(from = "+919876500000/TYPE=PLMN"))

        assertEquals("+919876500000", message?.from)
    }

    @Test
    fun `leaves an email sender alone`() {
        val message = parse(MmsPdu.retrieveConf(from = "sender@mmsc.example.in"))

        assertEquals("sender@mmsc.example.in", message?.from)
    }

    @Test
    fun `reads every recipient`() {
        val message =
            parse(
                MmsPdu.retrieveConf(
                    to = listOf("+919876511111/TYPE=PLMN", "+919876522222/TYPE=PLMN"),
                ),
            )

        assertEquals(listOf("+919876511111", "+919876522222"), message?.to)
    }

    @Test
    fun `reads the subject`() {
        val message = parse(MmsPdu.retrieveConf(subject = "Trip photos"))

        assertEquals("Trip photos", message?.subject)
    }

    @Test
    fun `reads a subject that is not ASCII`() {
        val message = parse(MmsPdu.retrieveConf(subject = "नमस्ते", subjectCharset = MmsPdu.CHARSET_UTF_8))

        assertEquals("नमस्ते", message?.subject)
    }

    @Test
    fun `reads the message id the acknowledgement needs`() {
        val message = parse(MmsPdu.retrieveConf(messageId = "<5Cprdz@mmsc.example.in>"))

        assertEquals("<5Cprdz@mmsc.example.in>", message?.messageId)
    }

    @Test
    fun `reads the transaction id`() {
        val message = parse(MmsPdu.retrieveConf(transactionId = "NOK5CprdzLbQ"))

        assertEquals("NOK5CprdzLbQ", message?.transactionId)
    }

    @Test
    fun `turns the date into milliseconds`() {
        val message = parse(MmsPdu.retrieveConf(sentAtSeconds = 1_796_489_000))

        assertEquals(1_796_489_000_000L, message?.sentAt)
    }

    @Test
    fun `falls back to the time of arrival when the date is missing`() {
        val message = parse(MmsPdu.retrieveConf(sentAtSeconds = null))

        assertEquals(RECEIVED_AT, message?.sentAt)
    }

    @Test
    fun `reads an image part whole`() {
        val photo = ByteArray(64) { it.toByte() }
        val message =
            parse(MmsPdu.retrieveConf(parts = listOf(Part(contentType = CT_IMAGE_JPEG, data = photo))))

        val part = message?.parts?.single()
        assertEquals("image/jpeg", part?.contentType)
        assertEquals(photo.toList(), part?.data?.toList())
        assertNull("an image is not text", part?.text)
    }

    @Test
    fun `reads the name a part was given`() {
        val message =
            parse(
                MmsPdu.retrieveConf(
                    parts = listOf(Part(contentType = CT_IMAGE_JPEG, name = "beach.jpg", data = byteArrayOf(1))),
                ),
            )

        assertEquals("beach.jpg", message?.parts?.single()?.name)
    }

    @Test
    fun `reads the content id the slideshow refers to`() {
        val message =
            parse(
                MmsPdu.retrieveConf(
                    parts = listOf(Part(contentId = "<text_0>", data = "hi".toByteArray())),
                ),
            )

        assertEquals("<text_0>", message?.parts?.single()?.contentId)
    }

    @Test
    fun `decodes a text part in UTF-8`() {
        val message =
            parse(
                MmsPdu.retrieveConf(
                    parts =
                        listOf(
                            Part(
                                charset = MmsPdu.CHARSET_UTF_8,
                                data = "नमस्ते".toByteArray(Charsets.UTF_8),
                            ),
                        ),
                ),
            )

        assertEquals("नमस्ते", message?.parts?.single()?.text)
    }

    @Test
    fun `decodes a text part in Latin-1`() {
        val message =
            parse(
                MmsPdu.retrieveConf(
                    parts =
                        listOf(
                            Part(
                                charset = MmsPdu.CHARSET_ISO_8859_1,
                                data = "café".toByteArray(Charsets.ISO_8859_1),
                            ),
                        ),
                ),
            )

        assertEquals("café", message?.parts?.single()?.text)
    }

    @Test
    fun `decodes a part a gateway sent as base64`() {
        val message =
            parse(
                MmsPdu.retrieveConf(
                    parts =
                        listOf(
                            Part(
                                transferEncoding = "base64",
                                data = "c2VlIHlvdSBhdCA3".toByteArray(),
                            ),
                        ),
                ),
            )

        assertEquals("see you at 7", message?.parts?.single()?.text)
    }

    @Test
    fun `decodes a part a gateway sent quoted-printable`() {
        val message =
            parse(
                MmsPdu.retrieveConf(
                    parts =
                        listOf(
                            Part(
                                charset = MmsPdu.CHARSET_UTF_8,
                                transferEncoding = "quoted-printable",
                                data = "caf=C3=A9 at=\r\n 7".toByteArray(Charsets.ISO_8859_1),
                            ),
                        ),
                ),
            )

        assertEquals("café at 7", message?.parts?.single()?.text)
    }

    @Test
    fun `reads a content type this app has no number for`() {
        val message =
            parse(
                MmsPdu.retrieveConf(
                    parts =
                        listOf(
                            Part(
                                contentType = null,
                                contentTypeText = "application/smil",
                                data = "<smil/>".toByteArray(),
                            ),
                        ),
                ),
            )

        assertEquals("application/smil", message?.parts?.single()?.contentType)
        assertEquals("<smil/>", message?.parts?.single()?.text)
    }

    @Test
    fun `keeps the parts in the order they were composed`() {
        val message =
            parse(
                MmsPdu.retrieveConf(
                    parts =
                        listOf(
                            Part(contentTypeText = "application/smil", data = "<smil/>".toByteArray()),
                            Part(contentType = CT_TEXT_PLAIN, data = "look".toByteArray()),
                            Part(contentType = CT_IMAGE_JPEG, data = byteArrayOf(0xFF.toByte(), 0xD8.toByte())),
                        ),
                ),
            )

        assertEquals(
            listOf("application/smil", "text/plain", "image/jpeg"),
            message?.parts?.map { it.contentType },
        )
    }

    @Test
    fun `steps over a part header it has never heard of`() {
        val message =
            parse(
                MmsPdu.retrieveConf(
                    parts =
                        listOf(
                            Part(
                                contentId = "<text_0>",
                                unknownHeader = true,
                                data = "still read".toByteArray(),
                            ),
                        ),
                ),
            )

        assertEquals("still read", message?.parts?.single()?.text)
        assertEquals("<text_0>", message?.parts?.single()?.contentId)
    }

    @Test
    fun `reads a body that is one part and no multipart around it`() {
        // Permitted by the spec and sent by some gateways: Content-Type names
        // the part's own type and the body is that part, to the end of the PDU.
        val photo = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0x01, 0x02)
        val message =
            parse(
                MmsPdu.retrieveConf(multipartType = CT_IMAGE_JPEG, body = photo),
            )

        val part = message?.parts?.single()
        assertEquals("image/jpeg", part?.contentType)
        assertEquals(photo.toList(), part?.data?.toList())
    }

    @Test
    fun `prefers the content location to the content type's name`() {
        val message =
            parse(
                MmsPdu.retrieveConf(
                    parts =
                        listOf(
                            Part(
                                contentType = CT_IMAGE_JPEG,
                                name = "part.jpg",
                                location = "beach.jpg",
                                data = byteArrayOf(1),
                            ),
                        ),
                ),
            )

        assertEquals("beach.jpg", message?.parts?.single()?.name)
    }

    @Test
    fun `refuses a part whose headers claim to run past the end`() {
        // Header length 99 over two bytes of headers.
        val body = byteArrayOf(0x01, 0x63, 0x02, 0x01, 0x83.toByte()) + "hi".toByteArray()

        assertNull(parse(MmsPdu.retrieveConf(body = body)))
    }

    @Test
    fun `reads a part past a header whose value is the wrong shape`() {
        // The declared header length, not where reading a malformed header
        // happened to stop, is what says where the data begins.
        val message =
            parse(
                MmsPdu.retrieveConf(
                    parts = listOf(Part(oddHeader = true, data = "intact".toByteArray())),
                ),
            )

        assertEquals("intact", message?.parts?.single()?.text)
    }

    @Test
    fun `reads a body wrapped as multipart-mixed`() {
        val message =
            parse(
                MmsPdu.retrieveConf(
                    multipartType = MmsPdu.CT_MULTIPART_MIXED,
                    parts = listOf(Part(data = "mixed".toByteArray())),
                ),
            )

        assertEquals("mixed", message?.parts?.single()?.text)
    }

    @Test
    fun `reads a part past a content type whose parameter overruns it`() {
        // `image/jpeg`, then a parameter named X whose text value has no
        // terminator inside the block -- so reading it runs into the data.
        // The block's declared length is what says where the data begins.
        val typeBlock = "image/jpeg\u0000X\u0000".toByteArray(Charsets.ISO_8859_1) + byteArrayOf(0x41)
        val message =
            parse(
                MmsPdu.retrieveConf(
                    parts = listOf(Part(rawTypeBlock = typeBlock, data = "0\u0000intact".toByteArray())),
                ),
            )

        val part = message?.parts?.single()
        assertEquals("image/jpeg", part?.contentType)
        assertEquals("0\u0000intact".toByteArray().toList(), part?.data?.toList())
    }

    @Test
    fun `accepts a message with no parts at all`() {
        val message = parse(MmsPdu.retrieveConf(parts = emptyList()))

        assertNotNull(message)
        assertEquals(emptyList<Any>(), message?.parts)
    }

    @Test
    fun `reads a content type written with no length in front of it`() {
        // Constrained-media: the number on its own, which is what a phone
        // sends for a part that carries no parameters.
        val message =
            parse(
                MmsPdu.retrieveConf(
                    parts = listOf(Part(contentType = CT_IMAGE_JPEG, bareContentType = true, data = byteArrayOf(7))),
                ),
            )

        assertEquals("image/jpeg", message?.parts?.single()?.contentType)
    }

    @Test
    fun `reads a spelt-out content type written with no length in front of it`() {
        val message =
            parse(
                MmsPdu.retrieveConf(
                    parts =
                        listOf(
                            Part(
                                contentTypeText = "application/smil",
                                bareContentType = true,
                                data = "<smil/>".toByteArray(),
                            ),
                        ),
                ),
            )

        assertEquals("application/smil", message?.parts?.single()?.contentType)
    }

    @Test
    fun `reads the body past a message content type whose parameter overruns it`() {
        // multipart.related, then a parameter whose text value has no
        // terminator inside the block, so reading it runs into the body.
        val contentType = byteArrayOf(0x04, 0xB3.toByte(), 0x58, 0x00, 0x41)
        val message =
            parse(
                MmsPdu.retrieveConf(
                    rawContentType = contentType,
                    parts = listOf(Part(data = byteArrayOf(0x61, 0x00, 0x62, 0x63))),
                ),
            )

        assertEquals(
            listOf<Byte>(0x61, 0x00, 0x62, 0x63),
            message
                ?.parts
                ?.single()
                ?.data
                ?.toList(),
        )
    }

    @Test
    fun `refuses a message whose headers stop before the body`() {
        assertNull(parse(MmsPdu.retrieveConf(withContentType = false)))
    }

    @Test
    fun `refuses a delivery report that happens to carry a body`() {
        assertNull(parse(MmsPdu.retrieveConf(messageType = MmsPdu.TYPE_DELIVERY_IND)))
    }

    @Test
    fun `steps over a header named in words rather than numbered`() {
        val message =
            parse(
                MmsPdu.retrieveConf(
                    subject = "Trip photos",
                    trailing = MmsPdu.unknownApplicationHeader(),
                ),
            )

        assertEquals("Trip photos", message?.subject)
        assertEquals("see you at 7", message?.parts?.single()?.text)
    }

    @Test
    fun `a header named in words whose value is not text does not swallow the next field`() {
        // Not what the spec says an application header carries, but a parser
        // that read the name as a value would step into the field after it --
        // here the Content-Type that frames the body.
        val message =
            parse(
                MmsPdu.retrieveConf(
                    subject = "Trip photos",
                    trailing = MmsPdu.unknownApplicationHeader(numericValue = true),
                ),
            )

        assertEquals("Trip photos", message?.subject)
        assertEquals("see you at 7", message?.parts?.single()?.text)
    }

    @Test
    fun `steps over the three shapes of numbered header it does not read`() {
        val trailing =
            MmsPdu.unknownShortHeader() + MmsPdu.unknownTextHeader() + MmsPdu.unknownLengthPrefixedHeader()
        val message = parse(MmsPdu.retrieveConf(subject = "Trip photos", trailing = trailing))

        assertEquals("Trip photos", message?.subject)
        assertEquals("see you at 7", message?.parts?.single()?.text)
    }

    @Test
    fun `refuses a part whose header length overflows`() {
        // 0x80000000 as a uintvar: an Int cannot hold it, and the wrap must
        // not be read as a position inside the PDU.
        val overflowingLength = byteArrayOf(0x88.toByte(), 0x80.toByte(), 0x80.toByte(), 0x80.toByte(), 0x00)
        val body =
            byteArrayOf(0x01) + overflowingLength + byteArrayOf(0x02, 0x01, 0x83.toByte()) + "hi".toByteArray()

        assertNull(parse(MmsPdu.retrieveConf(body = body)))
    }

    @Test
    fun `refuses a notification rather than reading it as a message`() {
        assertNull(parse(MmsPdu.notification()))
    }

    @Test
    fun `refuses a part that claims more bytes than it carries`() {
        // One part, two header bytes, and a claim of 99 bytes of data over two.
        val body = byteArrayOf(0x01, 0x02, 0x63, 0x01, 0x83.toByte()) + "hi".toByteArray()

        assertNull(parse(MmsPdu.retrieveConf(body = body)))
    }

    @Test
    fun `ignores padding after the last part`() {
        // A carrier may pad; the part lengths are what frames the body, so
        // trailing bytes are not a reason to drop a message that parsed.
        val body = MmsPdu.multipartBody(listOf(Part(data = "hi".toByteArray()))) + byteArrayOf(0x00, 0x00)

        assertEquals("hi", parse(MmsPdu.retrieveConf(body = body))?.parts?.single()?.text)
    }

    @Test
    fun `refuses a truncated PDU at every length rather than throwing`() {
        val whole = MmsPdu.retrieveConf()

        for (length in whole.indices) {
            assertNull("truncated to $length bytes", parse(whole.copyOf(length)))
        }
        assertNotNull(parse(whole))
    }

    @Test
    fun `refuses a body whose part count is a lie`() {
        val body = byteArrayOf(0x09) + MmsPdu.multipartBody(listOf(Part(data = "hi".toByteArray()))).drop(1)

        assertNull(parse(MmsPdu.retrieveConf(body = body)))
    }

    @Test
    fun `reads the fields in whatever order the gateway sent them`() {
        val ordered = parse(MmsPdu.retrieveConf(subject = "Trip photos"))
        val shuffled = parse(MmsPdu.retrieveConf(subject = "Trip photos", reverseHeaders = true))

        assertEquals(ordered?.subject, shuffled?.subject)
        assertEquals(ordered?.from, shuffled?.from)
        assertEquals(ordered?.messageId, shuffled?.messageId)
        assertEquals(ordered?.parts?.single()?.text, shuffled?.parts?.single()?.text)
    }

    private companion object {
        /** A fixed instant, so a test never depends on the clock. */
        const val RECEIVED_AT = 1_796_490_000_000L
    }
}
