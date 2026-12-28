package app.smsorganizer.core.domain

import kotlinx.coroutines.flow.first

/**
 * **Anywhere that composes and sends *new* content needs the phone unlocked while the app lock is on**
 * (ADR-0049, superseding ADR-0027 decision 6 for these two paths). Called by the entry points that compose from
 * outside the app's screens: a notification's Reply and the call screen's quick reply. The app's own screens are
 * behind the lock already.
 *
 * **Not called from [SendMessage], on purpose.** A retry of a message the user already wrote and approved -- the
 * send-failure notification's Retry, a scheduled message's Retry and its alarm -- goes through [SendMessage] too and
 * stays allowed while locked. The asymmetry is the owner's decision: Retry re-sends approved words; Reply composes
 * new ones from a locked phone.
 *
 * **"Locked" is the phone's keyguard ([deviceLocked]), not the app's own lock state.** [AppLock] stays `OPEN` after
 * the user leaves the app until they next come back to it, so a background reply checked against it would pass.
 *
 * A refusal **says so** -- a silent one leaves the user believing something was sent -- and **stores nothing**: a
 * refused text saved as a failed message would hand it to the exempt Retry, which sends while locked.
 */
class RefuseComposeWhileLocked(
    private val deviceLocked: () -> Boolean,
    private val settings: SettingsRepository,
    private val notifier: Notifier,
) {
    /**
     * @return true when the send must not happen; the user has then been told. [threadId] names a conversation
     * notification to take down (the platform leaves a reply field spinning until it is updated); the message stays
     * unread.
     */
    suspend operator fun invoke(
        recipient: String,
        body: String,
        threadId: Long? = null,
    ): Boolean {
        if (!deviceLocked() || !settings.appLock.first().enabled) return false
        notifier.notifyUnlockToSend(recipient, body)
        threadId?.let(notifier::cancel)
        return true
    }
}
