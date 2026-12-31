package app.smsorganizer.core.domain

/**
 * Asks for a message that is still at the carrier, again (step 1.5d-ii) -- the
 * display half of TC-MMS-03, and what the button on a waiting bubble does.
 *
 * The MMS counterpart of [RetrySend], and the same shape for the same reason:
 * an id in, the row re-read, a guard, then the work. The screen drew its bubble
 * from a read that has already happened, and between that and the tap the
 * message may have arrived, the row may be gone, or the carrier's own expiry may
 * have passed. Only the provider knows, so only the provider is asked.
 *
 * @param now the clock, injected, because the one decision in here is a
 *   comparison against it.
 */
class DownloadWaitingMms(
    private val messages: MessageRepository,
    private val fetcher: MmsFetcher,
    private val now: () -> Long = System::currentTimeMillis,
) {
    /** Whether asking could do anything on this device; a screen says so instead of offering (step 2.33). */
    fun canDownload(): Boolean = fetcher.canFetch()

    /**
     * Nothing happens where there is no waiting row, and nothing happens where
     * the carrier has already dropped the message.
     *
     * The expiry is checked here *as well as* on the screen, and the two are
     * not the same check: the screen hides the button from a message it can see
     * has expired, and this refuses a message that expired while the screen was
     * open. `exp` is the carrier's promise about how long it will hold the
     * message, and past it the fetch returns an error that would be recorded on
     * the row as a fresh failure -- so the honest thing is not to spend the
     * user's mobile data on it (docs/04 §2).
     *
     * The failure is cleared *before* the platform is asked, not after: if the
     * clearing works and the asking does not, the user is offered the button
     * again, which is right. The other order leaves a bubble that says the last
     * attempt failed while a new one is already running, and a second tap then
     * fetches the same message twice.
     */
    suspend operator fun invoke(messageId: Long) {
        // Asked before the failure flag is cleared: a device that cannot fetch must not look as if it had.
        val request = messages.waitingMms(messageId)?.takeIf { canDownload() } ?: return
        val expiresAt = request.expiresAt
        if (expiresAt != null && expiresAt < now()) return

        messages.clearMmsDownloadFailure(messageId)
        fetcher.fetch(request)
    }
}
