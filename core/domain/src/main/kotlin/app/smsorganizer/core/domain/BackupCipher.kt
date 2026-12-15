package app.smsorganizer.core.domain

/**
 * Encrypts an export and decrypts an import with a passphrase (FR-B4, step 2.7c, ADR-0026).
 *
 * **The passphrase is handed over, not copied**: each function takes ownership of the `CharArray` and zeroes it once
 * the key has been derived, so a caller must not use it again. Deriving the key is **slow on purpose** (a second or
 * more on a phone), so it happens when the stream is first opened, which is on the dispatcher the export or import
 * runs on and never on the main thread.
 */
interface BackupCipher {
    /** [destination] whose stream encrypts what is written to it. [BackupDestination.discard] is passed through. */
    fun encrypting(
        destination: BackupDestination,
        passphrase: CharArray,
    ): BackupDestination

    /**
     * [source] whose stream decrypts what is read from it. The key is derived **once**, however many times the file
     * is opened (import reads it twice). A wrong passphrase and a damaged file are the same failure and both surface
     * as a [BackupFormatException] from the first read that fails: the cipher cannot tell them apart.
     */
    fun decrypting(
        source: BackupSource,
        passphrase: CharArray,
    ): BackupSource

    /** Whether the file starts with this format's magic: a plain XML backup is never offered a passphrase. */
    fun isEncrypted(source: BackupSource): Boolean
}

/** Why a passphrase was refused. */
enum class PassphraseProblem { TOO_SHORT, MISMATCH }

/**
 * The rule for a new passphrase (ADR-0026): **at least [MIN_LENGTH] characters, entered twice**, and nothing else.
 * Length is what counts, and a composition rule that rejects a good passphrase is worse than none.
 */
object PassphrasePolicy {
    const val MIN_LENGTH = 12

    /** Null when [first] may be used. Length is in characters a person sees (code points), not UTF-16 units. */
    fun check(
        first: CharArray,
        second: CharArray,
    ): PassphraseProblem? =
        when {
            Character.codePointCount(first, 0, first.size) < MIN_LENGTH -> PassphraseProblem.TOO_SHORT
            !first.contentEquals(second) -> PassphraseProblem.MISMATCH
            else -> null
        }
}
