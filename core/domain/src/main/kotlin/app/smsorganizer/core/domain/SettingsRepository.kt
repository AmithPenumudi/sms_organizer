package app.smsorganizer.core.domain

import app.smsorganizer.core.model.AppLockSettings
import app.smsorganizer.core.model.AutoCleanSettings
import app.smsorganizer.core.model.MessageChannelId
import app.smsorganizer.core.model.ThemePreference
import kotlinx.coroutines.flow.Flow

/**
 * The user's own preferences (`02-architecture.md` §3.3, step 1.8).
 *
 * **Deliberately not in the encrypted database.** The app database holds what
 * Android does not know about the user's messages and is unreadable without a
 * key wrapped by the Keystore (NFR-2, ADR-0002). Losing that key should cost
 * the user their labels, not their theme, so preferences live in a DataStore
 * file of their own -- which `allowBackup=false` still keeps off any cloud.
 * Nothing in here is message content, a sender or an extracted code.
 *
 * The interface is here, next to every other repository interface, and the
 * DataStore implementation is in `core:datastore`: that is what lets
 * `core:domain`, `core:testing` and the features talk about settings without
 * any of them seeing a `Context` (docs/03 §1).
 *
 * It grows one preference per step, as the plan reaches them: auto-clean in 2.3
 * (FR-S8), OTP masking during a call in 2.3 (FR-S11), the app lock in 2.8
 * (FR-P1). Step 1.8 built the screen and this interface for one preference,
 * because a screen is the cheapest thing to add the second preference to and
 * the most expensive thing to add the first one to.
 */
interface SettingsRepository {
    /**
     * Light, dark, or whatever the phone is doing (FR-U1).
     *
     * A `Flow`, and the whole of **TC-THEME-01** rests on it: the choice has to
     * reach the theme wrapped around every screen without anything being
     * recreated, so the composition root collects this and nothing re-reads it.
     *
     * **It never fails and never completes.** A preferences file that cannot be
     * read emits [ThemePreference.FOLLOW_SYSTEM] -- FR-U1's default -- because
     * the alternative is an app that will not draw a screen over a colour. The
     * same goes for a stored value no [ThemePreference] answers to, which is
     * what a downgrade from a later version that added a value would leave
     * behind.
     */
    val theme: Flow<ThemePreference>

    /**
     * Remembers [theme] (FR-U1: "The choice persists across restarts",
     * **TC-THEME-02**), and re-emits it from [theme] to everyone collecting.
     *
     * `suspend` because it writes a file. Setting the preference that is already
     * stored rewrites it and changes nothing anybody can see.
     */
    suspend fun setTheme(theme: ThemePreference)

    /**
     * FR-S11, off by default: while a call is in progress, one-time codes are
     * masked until tapped, and the Copy OTP notification action is not offered.
     *
     * **Never fails**, like [theme]: a preferences file that cannot be read is the
     * default -- off, which is the state of every phone that never touched it.
     */
    val maskOtpDuringCall: Flow<Boolean>

    /**
     * FR-S8, step 2.3c (ADR-0021): the two auto-clean switches and their N. Off by
     * default, and **never fails**: a file that cannot be read is "off", the state of a
     * phone that never turned it on, and a stored N below its minimum is lifted to it.
     */
    val autoClean: Flow<AutoCleanSettings>

    /** Remembers [settings], with each N lifted to its minimum. */
    suspend fun setAutoClean(settings: AutoCleanSettings)

    /** Remembers the choice; re-emitted from [maskOtpDuringCall]. */
    suspend fun setMaskOtpDuringCall(enabled: Boolean)

    /**
     * FR-P1, step 2.8 (ADR-0027): the app lock. Off by default, **never fails**, and the one
     * preference whose unreadable-file answer is not the default: a file that cannot be read is
     * [AppLockSettings.UNREADABLE] (on), because off would open the app to anyone holding the phone.
     * A file that is *present but corrupt* is replaced with an empty one by the store's corruption
     * handler and reads as off: that case fails open and the ADR says so.
     */
    val appLock: Flow<AppLockSettings>

    /** Remembers [settings], with a grace period the screen could have offered. */
    suspend fun setAppLock(settings: AppLockSettings)

    /**
     * FR-S12, step 2.10: which notification channels the user has switched
     * **off** in the app. Empty by default -- every channel notifies until the
     * user says otherwise.
     *
     * **The disabled ones are stored, not the enabled ones**, so that a channel
     * added in a later version defaults to notifying rather than to silence. A
     * stored set of *enabled* channels would mean every existing install
     * silently refusing a new channel it had never heard of, which is the
     * failure mode nobody would report: a notification that does not arrive
     * looks like no message.
     *
     * **Never fails**, like [theme]: a preferences file that cannot be read is
     * the empty set, which notifies. That direction is deliberate and
     * [ClassifyAndNotify] fails open the same way -- the one thing worse than an
     * unwanted notification is a message the user was never told about
     * (ADR-0041).
     *
     * Only [MessageChannelId.switchable] can appear here. Nothing enforces that
     * on the way in, because nothing reads the set for a channel outside it:
     * see [MessageChannelId.switchable] for why `SEND_FAILED` is not offered.
     */
    val disabledChannels: Flow<Set<MessageChannelId>>

    /**
     * Switches one channel's notifications on or off (FR-S12).
     *
     * One channel at a time rather than the whole set, because the whole set
     * would make the screen read-modify-write it: two switches flipped quickly
     * would each write back the set as it was when that row was drawn, and the
     * first change would vanish. Here the read and the write are one atomic
     * edit of the store.
     */
    suspend fun setChannelEnabled(
        channel: MessageChannelId,
        enabled: Boolean,
    )
}
