package app.smsorganizer.core.domain

import app.smsorganizer.core.model.ImportedSms
import java.io.InputStream

/** Opens the file the user chose, once per pass: import reads it twice (step 2.7b, ADR-0025). */
fun interface BackupSource {
    fun open(): InputStream
}

/**
 * The file is not a backup this version can read: not well-formed (truncated or not XML at all), not an `<smses>`
 * document, or a message in it lacks something it cannot be written without. [reason] says which, **without quoting the
 * file**: it goes on the screen and in the log, and a message body or a number must not (CLAUDE.md).
 */
class BackupFormatException(
    val reason: String,
    cause: Throwable? = null,
) : Exception(reason, cause)

/** What was in the file that is not an SMS this version writes. Valid once [BackupParse.messages] has been read to
 * the end. */
data class ReadReport(
    val mmsSkipped: Int = 0,
    val unsupportedSkipped: Int = 0,
)

/**
 * A backup file being read: [messages] pulls one SMS at a time, so nothing is held. **It throws [BackupFormatException]
 * from the iteration**, at the point the file turns out to be unreadable, which is why import reads the whole file
 * once before it writes anything.
 */
interface BackupParse {
    val messages: Sequence<ImportedSms>

    val report: ReadReport
}

interface BackupReader {
    fun read(input: InputStream): BackupParse
}
