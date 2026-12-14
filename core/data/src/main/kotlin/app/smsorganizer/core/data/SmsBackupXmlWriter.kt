package app.smsorganizer.core.data

import android.util.Xml
import app.smsorganizer.core.domain.BackupWriter
import app.smsorganizer.core.domain.BackupWriterFactory
import app.smsorganizer.core.model.Message
import app.smsorganizer.core.model.MessageBox
import org.xmlpull.v1.XmlSerializer
import java.io.OutputStream
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.UUID

/**
 * Writes SMS in the XML format SMS Backup & Restore writes (FR-B1, step 2.7a, ADR-0005): a `<smses>` element with one
 * `<sms>` per message and every value an attribute, so that another app can read what this one writes and the user can
 * leave.
 *
 * **Streaming**: an [XmlSerializer] over the output stream, one element at a time; nothing is accumulated.
 *
 * **XML 1.0 cannot carry every character an SMS can** (the controls other than tab, newline and carriage return, and a
 * lone surrogate). The serializer would throw and abandon the file, so those are replaced with U+FFFD before writing
 * and
 * the message is counted in [sanitised]: a replaced character the user is told about, not a corrupt backup. A
 * newline in a
 * body is kept (the serializer writes it as a character reference inside the attribute).
 *
 * `read`, `date_sent` and `sub_id` carry what the provider holds; the attributes this app has no value for (`protocol`,
 * `toa`, `sc_toa`, `service_center`, `status`, `locked`, `subject`) are written as SMS Backup & Restore writes an
 * absent
 * one, so a reader that expects the attribute finds it. `contact_name` is always `(Unknown)`: names live in the user's
 * contacts, not in this file.
 */
class SmsBackupXmlWriter(
    out: OutputStream,
    count: Int,
    backupDate: Long,
    zone: ZoneId,
) : BackupWriter {
    private val xml: XmlSerializer = Xml.newSerializer()
    private val readable = DateTimeFormatter.ofPattern("MMM d, yyyy h:mm:ss a").withZone(zone)

    override var sanitised: Int = 0
        private set

    init {
        xml.setOutput(out, "UTF-8")
        xml.startDocument("UTF-8", true)
        xml.text("\n")
        xml.startTag(null, "smses")
        xml.attribute(null, "count", count.toString())
        xml.attribute(null, "backup_set", UUID.randomUUID().toString())
        xml.attribute(null, "backup_date", backupDate.toString())
        xml.attribute(null, "type", "full")
    }

    override fun write(message: Message): Boolean {
        val type = type(message.box) ?: return false
        var changed = false

        fun safe(text: String): String {
            val (clean, replaced) = xmlSafe(text)
            changed = changed || replaced
            return clean
        }

        xml.text("\n  ")
        xml.startTag(null, "sms")
        xml.attribute(null, "protocol", "0")
        xml.attribute(null, "address", safe(message.address))
        xml.attribute(null, "date", message.timestamp.toString())
        xml.attribute(null, "type", type.toString())
        xml.attribute(null, "subject", "null")
        xml.attribute(null, "body", safe(message.body))
        xml.attribute(null, "toa", "null")
        xml.attribute(null, "sc_toa", "null")
        xml.attribute(null, "service_center", "null")
        xml.attribute(null, "read", if (message.isRead) "1" else "0")
        xml.attribute(null, "status", "-1")
        xml.attribute(null, "locked", "0")
        xml.attribute(null, "date_sent", (message.sentAt ?: 0L).toString())
        xml.attribute(null, "sub_id", message.subscriptionId.toString())
        xml.attribute(null, "readable_date", readable.format(Instant.ofEpochMilli(message.timestamp)))
        xml.attribute(null, "contact_name", "(Unknown)")
        xml.endTag(null, "sms")
        if (changed) sanitised++
        return true
    }

    override fun finish() {
        xml.text("\n")
        xml.endTag(null, "smses")
        // `endDocument` closes what is open **and flushes** (the `XmlSerializer` contract), so no separate flush follows it.
        xml.endDocument()
    }

    /** The provider's `type` column for a box: the same integers `MessageBox` was read from. */
    private fun type(box: MessageBox): Int? =
        when (box) {
            MessageBox.INBOX -> TYPE_INBOX
            MessageBox.SENT -> TYPE_SENT
            MessageBox.DRAFT -> TYPE_DRAFT
            MessageBox.OUTBOX -> TYPE_OUTBOX
            MessageBox.FAILED -> TYPE_FAILED
            MessageBox.QUEUED -> TYPE_QUEUED
            MessageBox.UNKNOWN -> null
        }

    private companion object {
        const val TYPE_INBOX = 1
        const val TYPE_SENT = 2
        const val TYPE_DRAFT = 3
        const val TYPE_OUTBOX = 4
        const val TYPE_FAILED = 5
        const val TYPE_QUEUED = 6
    }
}

/** The factory the container hands to `ExportMessages`. */
class SmsBackupXmlWriterFactory(
    private val zone: () -> ZoneId = { ZoneId.systemDefault() },
) : BackupWriterFactory {
    override fun open(
        out: OutputStream,
        count: Int,
        backupDate: Long,
    ): BackupWriter = SmsBackupXmlWriter(out, count, backupDate, zone())
}

/**
 * [text] with every character XML 1.0 cannot carry replaced by U+FFFD, and whether any was. Allowed: tab, newline,
 * carriage return, U+0020 to U+D7FF, a **valid surrogate pair**, and U+E000 to U+FFFD. A lone surrogate, the other
 * controls, and U+FFFE and U+FFFF are replaced.
 */
internal fun xmlSafe(text: String): Pair<String, Boolean> {
    var out: StringBuilder? = null
    var i = 0
    while (i < text.length) {
        val pair = isSurrogatePairAt(text, i)
        if (pair || isXmlChar(text[i])) {
            out?.append(text[i])
            if (pair) out?.append(text[i + 1])
            i += if (pair) 2 else 1
        } else {
            if (out == null) out = StringBuilder(text.length).append(text, 0, i)
            out.append(REPLACEMENT)
            i++
        }
    }
    return if (out == null) text to false else out.toString() to true
}

private fun isSurrogatePairAt(
    text: String,
    i: Int,
): Boolean = Character.isHighSurrogate(text[i]) && i + 1 < text.length && Character.isLowSurrogate(text[i + 1])

/** A BMP character XML 1.0 allows (surrogates are handled as pairs by the caller). */
private fun isXmlChar(c: Char): Boolean =
    c == '\t' || c == '\n' || c == '\r' || c.code in FIRST_PRINTABLE..LAST_BEFORE_SURROGATES ||
        c.code in FIRST_AFTER_SURROGATES..LAST_ALLOWED

private const val REPLACEMENT = '\uFFFD'
private const val FIRST_PRINTABLE = 0x20
private const val LAST_BEFORE_SURROGATES = 0xD7FF
private const val FIRST_AFTER_SURROGATES = 0xE000
private const val LAST_ALLOWED = 0xFFFD
