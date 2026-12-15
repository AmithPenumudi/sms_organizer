package app.smsorganizer.core.data

import app.smsorganizer.core.domain.BackupFormatException
import app.smsorganizer.core.model.ImportedMms
import app.smsorganizer.core.model.ImportedPart
import app.smsorganizer.core.model.Message
import app.smsorganizer.core.model.MmsAddress
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserException
import java.util.Base64

/**
 * The `<mms>` element of a backup file (step 2.7d, ADR-0028), read with the parser already positioned on its start tag
 * and left after its end tag.
 *
 * **Strict where a message cannot be written without it** (the date, the box, a part's content type, bytes that really
 * are
 * base64) and lenient everywhere else, as the SMS reader is. A reason names a line and **never quotes the file**.
 *
 * Returns null, and the caller counts it as unsupported, for a message this version does not write: a box other than
 * the
 * four an MMS can be in, and a waiting notification (`m_type` 130), which is not a message.
 */
internal class MmsElementReader {
    fun read(parser: XmlPullParser): ImportedMms? {
        val line = parser.lineNumber

        // Every attribute first: reading the children moves the parser on, and its attributes with it.
        val attributes =
            (0 until parser.attributeCount).associate {
                parser.getAttributeName(it) to
                    parser.getAttributeValue(it)
            }

        fun attribute(name: String): String? = attributes[name]

        fun number(name: String): Long =
            attribute(name)?.toLongOrNull()
                ?: throw BackupFormatException("a picture message on line $line has no \"$name\" that is a number")

        val date = number("date")
        val box = number("msg_box")
        val type = attribute("m_type")?.toIntOrNull() ?: DEFAULT_TYPE
        val address = attribute("address")
        val dateSent = attribute("date_sent")?.toLongOrNull()?.takeIf { it > 0 }
        val children = readChildren(parser, line)
        if (box !in BOXES || type == TYPE_NOTIFICATION) return null
        return ImportedMms(
            date = date,
            dateSent = dateSent,
            box = box.toInt(),
            messageId = attribute("m_id").orAbsent(),
            contentType = attribute("ct_t").orAbsent() ?: DEFAULT_CONTENT_TYPE,
            messageType = type,
            isRead = attribute("read") != "0",
            isSeen = attribute("seen") != "0",
            subscriptionId = attribute("sub_id")?.toIntOrNull() ?: Message.UNKNOWN_SUBSCRIPTION,
            subject = attribute("sub").orAbsent(),
            addresses = children.addresses.ifEmpty { addressesFrom(address, box.toInt()) },
            parts = children.parts,
        )
    }

    private class Children(
        val parts: List<ImportedPart>,
        val addresses: List<MmsAddress>,
    )

    /** Everything between `<mms>` and `</mms>`: the `part` and `addr` elements, wherever the containers put them. */
    private fun readChildren(
        parser: XmlPullParser,
        line: Int,
    ): Children {
        val parts = mutableListOf<ImportedPart>()
        val addresses = mutableListOf<MmsAddress>()
        var depth = 1
        while (depth > 0) {
            when (parser.next()) {
                XmlPullParser.START_TAG -> {
                    when (parser.name) {
                        "part" -> parts += part(parser, line).also { parser.skipToEnd() }
                        "addr" -> addresses += address(parser).also { parser.skipToEnd() }
                        else -> depth++
                    }
                }

                XmlPullParser.END_TAG -> {
                    depth--
                }

                XmlPullParser.END_DOCUMENT -> {
                    throw XmlPullParserException("the document ended inside an element")
                }
            }
        }
        return Children(parts, addresses)
    }

    /** After an empty element's start tag: its end tag, and anything unexpected inside it. */
    private fun XmlPullParser.skipToEnd() {
        var depth = 1
        while (depth > 0) {
            when (next()) {
                XmlPullParser.START_TAG -> depth++
                XmlPullParser.END_TAG -> depth--
                XmlPullParser.END_DOCUMENT -> throw XmlPullParserException("the document ended inside an element")
            }
        }
    }

    private fun part(
        parser: XmlPullParser,
        messageLine: Int,
    ): ImportedPart {
        val line = parser.lineNumber
        val contentType =
            parser.getAttributeValue(null, "ct")?.takeIf { it.isNotBlank() }
                ?: throw BackupFormatException(
                    "a part of the picture message on line $messageLine (line $line) has no content type",
                )
        val text = parser.getAttributeValue(null, "text")
        val encoded = parser.getAttributeValue(null, "data")
        val data = encoded?.let { decode(it, line) }
        return ImportedPart(
            sequence = parser.getAttributeValue(null, "seq")?.toIntOrNull() ?: 0,
            contentType = contentType,
            name = parser.getAttributeValue(null, "name").orAbsent(),
            contentLocation = parser.getAttributeValue(null, "cl").orAbsent(),
            contentId = parser.getAttributeValue(null, "cid").orAbsent(),
            charset = parser.getAttributeValue(null, "chset")?.toIntOrNull() ?: 0,
            text = if (data == null) text.orAbsent() else null,
            data = data,
            omitted = parser.getAttributeValue(null, "x_omitted") == "1" && data == null && text.orAbsent() == null,
        )
    }

    private fun decode(
        encoded: String,
        line: Int,
    ): ByteArray =
        try {
            Base64.getMimeDecoder().decode(encoded)
        } catch (_: IllegalArgumentException) {
            throw BackupFormatException("an attachment on line $line is not valid base64")
        }

    private fun address(parser: XmlPullParser): MmsAddress =
        MmsAddress(
            address = parser.getAttributeValue(null, "address").orEmpty(),
            type = parser.getAttributeValue(null, "type")?.toIntOrNull() ?: TYPE_TO,
            charset = parser.getAttributeValue(null, "charset")?.toIntOrNull() ?: 0,
        )

    /**
     * A file with only the `address` attribute (`~`-joined): the sender first for a received message, then the rest.
     */
    private fun addressesFrom(
        joined: String?,
        box: Int,
    ): List<MmsAddress> =
        joined
            ?.split("~")
            ?.filter { it.isNotBlank() }
            ?.mapIndexed { i, a -> MmsAddress(a, if (box == INBOX && i == 0) TYPE_FROM else TYPE_TO) }
            .orEmpty()

    /** The format writes an absent value as the text `null`. */
    private fun String?.orAbsent(): String? = this?.takeIf { it != "null" && it.isNotEmpty() }

    private companion object {
        val BOXES = 1L..4L
        const val INBOX = 1
        const val TYPE_NOTIFICATION = 130
        const val DEFAULT_TYPE = 132
        const val DEFAULT_CONTENT_TYPE = "application/vnd.wap.multipart.related"
        const val TYPE_FROM = 137
        const val TYPE_TO = 151
    }
}
