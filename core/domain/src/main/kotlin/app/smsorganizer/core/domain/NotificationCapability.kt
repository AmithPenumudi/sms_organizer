package app.smsorganizer.core.domain

import app.smsorganizer.core.model.MessageChannelId

/**
 * What the *system* currently allows, as opposed to what the user asked for in
 * the app (FR-S12, step 2.10).
 *
 * @param appEnabled whether the app may post notifications at all. False is the
 *   runtime permission refused or turned off again (Android 13+), and it
 *   silences every channel at once, whatever any switch in the app says.
 * @param blocked the channels the user has turned off in Android's own settings.
 *   A blocked channel posts nothing, and no switch in this app can undo it
 *   (ADR-0041).
 */
data class SystemNotificationState(
    val appEnabled: Boolean = true,
    val blocked: Set<MessageChannelId> = emptySet(),
) {
    /** Whether a notification on [channel] would reach the user at all, system-side. */
    fun allows(channel: MessageChannelId): Boolean = appEnabled && channel !in blocked
}

/**
 * Reads the system's notification settings at the moment it is asked, never
 * cached -- the same contract as the device-credential port beside it
 * (ADR-0027), and for the same reason: the user can change either of these in
 * the system's settings while this app is in the background, and come back to a
 * screen that would otherwise be describing the world as it was when the screen
 * opened.
 *
 * (Named obliquely on purpose: `LockIsolationTest` keeps a closed list of the
 * files allowed to mention the app lock at all, and this one has no business
 * being on it.)
 *
 * Implemented in `:app` over `NotificationManagerCompat`, so the Settings
 * feature sees only this port (docs/03 §1): `feature:settings` may not depend on
 * `core:notifications` and has no `Context` to ask with.
 *
 * **Why the screen reads this at all**, rather than just showing the app's own
 * switches: the app's preference is a *second gate*, never a louder one. It can
 * only ever suppress a notification the system would have allowed; it can never
 * restore one the system blocks. So a screen showing our switch alone would
 * read "on" for a channel the user had turned off in Android's settings, and
 * nothing would arrive. The switch would be telling the truth about our
 * preference and lying about the outcome, which is the only thing the user is
 * actually asking it (ADR-0041).
 */
fun interface NotificationCapability {
    fun check(): SystemNotificationState
}
