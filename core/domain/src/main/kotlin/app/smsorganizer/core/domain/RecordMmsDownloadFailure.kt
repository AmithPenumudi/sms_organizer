package app.smsorganizer.core.domain

/**
 * Records that a fetch of a waiting message failed, on the row that stands for
 * it (step 1.5d-i).
 *
 * The MMS counterpart of [RecordSendStatus]: something the platform reported
 * about a transfer this app did not perform, written onto the row it concerns so
 * that a screen can offer to try again (TC-MMS-03). Without it a download that
 * fails -- mobile data off, carrier refusing -- is a line in logcat and a
 * message the user never learns about.
 *
 * Not folded into [ProcessIncomingMms]: that one's job is a message that
 * arrived, and this is the case where none did.
 */
class RecordMmsDownloadFailure(
    private val messages: MessageRepository,
) {
    suspend operator fun invoke(messageId: Long) {
        messages.recordMmsDownloadFailure(messageId)
    }
}
