package app.smsorganizer.core.data

import android.util.Xml
import app.smsorganizer.core.domain.BackupFormatException
import app.smsorganizer.core.domain.BackupParse
import app.smsorganizer.core.domain.BackupReader
import app.smsorganizer.core.domain.ReadReport
import app.smsorganizer.core.model.ImportedSms
import app.smsorganizer.core.model.Message
import app.smsorganizer.core.model.MessageBox
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserException
import java.io.InputStream

/**
 * Reads the XML SMS Backup & Restore writes (FR-B2, step 2.7b, ADR-0025): `<smses>` holding `<sms>` elements whose
 * values
 * are all attributes.
 *
 * **Streaming**: an `XmlPullParser` behind a `Sequence`, one element at a time. Nothing is accumulated, so the size of
 * the file is not the size of the memory.
 *
 * **Strict about what a message cannot be written without** (`address`, `date`, `type`, `body`, with a numeric `date`
 * and `type`), and **lenient about everything else**: other elements and attributes are ignored, a missing `read` means
 * read (so a restore does not light up every badge), a missing or zero `date_sent` is unknown. `<mms>` elements are
 * skipped whole and counted; an `<sms>` in a box outside 1 to 6 is skipped and counted.
 *
 * **A [BackupFormatException]'s reason never quotes the file** (it may be shown and logged; a body or a number must not
 * be): it names the problem and the line.
 */
class SmsBackupXmlReader : BackupReader {
    override fun read(input: InputStream): BackupParse = Parse(input)

    private class Parse(
        private val input: InputStream,
    ) : BackupParse {
        private var mms = 0
        private var unsupported = 0

        override val report: ReadReport get() = ReadReport(mms, unsupported)

        override val messages: Sequence<ImportedSms> =
            sequence {
                val parser = Xml.newPullParser()
                try {
                    parser.setInput(input, null)
                    expectRoot(parser)
                    var closed = false
                    while (parser.next() != XmlPullParser.END_DOCUMENT) {
                        if (parser.eventType == XmlPullParser.END_TAG && parser.name == ROOT) closed = true
                        if (parser.eventType != XmlPullParser.START_TAG) continue
                        when (parser.name) {
                            "sms" -> toMessage(parser)?.let { yield(it) }
                            "mms" -> mmsSkipped(parser)
                            else -> parser.skipElement()
                        }
                    }
                    // A file cut off between two elements can still end cleanly as far as the parser is concerned: the
                    // closing tag is what says the writer finished.
                    if (!closed) {
                        throw BackupFormatException(
                            "the file ends before its closing tag, so it is incomplete",
                        )
                    }
                } catch (malformed: XmlPullParserException) {
                    // The parser wraps what its stream threw: a decrypting stream's own reason (a wrong
                    // passphrase) is the truth, and "not well-formed XML" would send the user looking for the
                    // wrong problem.
                    throw underlying(malformed) ?: BackupFormatException(
                        "the file is not well-formed XML (near line ${parser.lineNumber})",
                        malformed,
                    )
                }
            }

        private fun underlying(failure: XmlPullParserException): BackupFormatException? =
            generateSequence<Throwable>(failure) { it.cause ?: (it as? XmlPullParserException)?.detail }
                .firstNotNullOfOrNull { it as? BackupFormatException }

        private fun expectRoot(parser: XmlPullParser) {
            while (parser.eventType != XmlPullParser.START_TAG) {
                if (parser.next() == XmlPullParser.END_DOCUMENT) throw BackupFormatException("the file is empty")
            }
            if (parser.name !=
                ROOT
            ) {
                throw BackupFormatException("the file is not an SMS backup (it has no <$ROOT> element)")
            }
        }

        private fun mmsSkipped(parser: XmlPullParser) {
            mms++
            parser.skipElement()
        }

        private fun toMessage(parser: XmlPullParser): ImportedSms? {
            val line = parser.lineNumber

            fun required(name: String): String =
                parser.getAttributeValue(null, name)
                    ?: throw BackupFormatException("a message on line $line has no \"$name\"")

            fun number(name: String): Long =
                required(name).toLongOrNull()
                    ?: throw BackupFormatException("a message on line $line has a \"$name\" that is not a number")

            val address = required("address")
            val date = number("date")
            val type = number("type")
            val body = required("body")
            val read = parser.getAttributeValue(null, "read")
            val dateSent = parser.getAttributeValue(null, "date_sent")?.toLongOrNull()?.takeIf { it > 0 }
            val sub = parser.getAttributeValue(null, "sub_id")?.toIntOrNull() ?: Message.UNKNOWN_SUBSCRIPTION
            parser.skipElement()
            val box = boxOf(type)
            if (box == null) {
                unsupported++
                return null
            }
            return ImportedSms(address, body, date, dateSent, box, isRead = read != "0", subscriptionId = sub)
        }

        private fun boxOf(type: Long): MessageBox? =
            when (type) {
                TYPE_INBOX -> MessageBox.INBOX
                TYPE_SENT -> MessageBox.SENT
                TYPE_DRAFT -> MessageBox.DRAFT
                TYPE_OUTBOX -> MessageBox.OUTBOX
                TYPE_FAILED -> MessageBox.FAILED
                TYPE_QUEUED -> MessageBox.QUEUED
                else -> null
            }

        /** Consumes up to and including this element's end tag, whatever is inside it. */
        private fun XmlPullParser.skipElement() {
            var depth = 1
            while (depth > 0) {
                when (next()) {
                    XmlPullParser.START_TAG -> depth++
                    XmlPullParser.END_TAG -> depth--
                    XmlPullParser.END_DOCUMENT -> throw XmlPullParserException("the document ended inside an element")
                }
            }
        }
    }

    private companion object {
        const val ROOT = "smses"

        // The provider's own `type` numbers, which is what the file carries.
        const val TYPE_INBOX = 1L
        const val TYPE_SENT = 2L
        const val TYPE_DRAFT = 3L
        const val TYPE_OUTBOX = 4L
        const val TYPE_FAILED = 5L
        const val TYPE_QUEUED = 6L
    }
}
