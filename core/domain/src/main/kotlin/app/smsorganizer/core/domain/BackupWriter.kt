package app.smsorganizer.core.domain

import app.smsorganizer.core.model.ExportableMms
import app.smsorganizer.core.model.Message
import java.io.OutputStream

/**
 * Writes messages into a backup file, one at a time (FR-B1, step 2.7). **It never holds the list**: a caller feeds it a
 * message and the message is gone, so the size of an export is the size of a page and not of the phone's history.
 */
interface BackupWriter {
    /**
     * Writes one SMS. Returns false when the message cannot be represented in the file at all (a box this version does
     * not know), in which case nothing was written for it.
     */
    fun write(message: Message): Boolean

    /**
     * Writes one multimedia message (step 2.7d, ADR-0028). [data] holds the bytes of the parts that fit; **a part
     * with no entry is left out** and the message is written without it. Returns false when the message cannot be
     * represented at all (a box this version does not know), in which case nothing was written for it.
     */
    fun writeMms(
        mms: ExportableMms,
        data: Map<Long, ByteArray>,
    ): Boolean

    /** Closes the document and flushes. Does **not** close the stream: the destination owns that. */
    fun finish()

    /** How many messages contained characters XML 1.0 cannot carry and had them replaced, so the user can be told. */
    val sanitised: Int
}

/** Opens a [BackupWriter] over a stream: [count] is the number of messages that will follow (the file's header says
 * so). */
fun interface BackupWriterFactory {
    fun open(
        out: OutputStream,
        count: Int,
        backupDate: Long,
    ): BackupWriter
}

/**
 * Where an export goes: a file the user chose (a SAF `Uri` in the app). **If the export fails the half-written file is
 * deleted**, so there is never a file that looks like a backup and is not one.
 */
interface BackupDestination {
    fun open(): OutputStream

    /** Removes what [open] created. Called when the export did not finish. Never throws. */
    suspend fun discard()
}
