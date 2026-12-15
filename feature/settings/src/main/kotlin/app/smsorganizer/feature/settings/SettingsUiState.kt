package app.smsorganizer.feature.settings

import app.smsorganizer.core.domain.AutoClean
import app.smsorganizer.core.domain.DeviceLockCapability
import app.smsorganizer.core.model.AppLockSettings
import app.smsorganizer.core.model.AutoCleanSettings
import app.smsorganizer.core.model.ThemePreference

/**
 * Immutable state of the Settings screen (docs/03 §2, step 1.8).
 *
 * One field, because there is one preference (FR-U1). Auto-clean (FR-S8, step
 * 2.3), OTP masking during a call (FR-S11, step 2.3) and the app lock (FR-P1,
 * step 2.8) each add one here.
 *
 * **There is deliberately no `isLoading`.** Every other screen in this app has
 * one, because "no messages" and "not read yet" are different claims about the
 * phone and showing one for the other is a lie. A preference has no such pair:
 * [ThemePreference.FOLLOW_SYSTEM] is both FR-U1's default and what the screen
 * shows for the frame before DataStore answers, so the placeholder and the
 * answer are the same state for a user who has never chosen. The cost is real
 * and named: a user who chose Dark sees light for that frame, at every cold
 * start, which is docs/07 §7.2 row 1.8-a and not something a spinner would fix.
 */
data class SettingsUiState(
    val theme: ThemePreference = ThemePreference.FOLLOW_SYSTEM,
    /** FR-S11: mask one-time codes while a call is in progress. Off by default. */
    val maskOtpDuringCall: Boolean = false,
    /** FR-S8 (ADR-0021): the two auto-clean switches and their N. Off by default. */
    val autoClean: AutoCleanSettings = AutoCleanSettings(),
    /** A change that would delete messages the user has not seen the count of, until they confirm it. */
    val confirming: AutoCleanConfirmation? = null,
    /** The count could not be worked out, so the change was **not** made. */
    val autoCleanCheckFailed: Boolean = false,
    /** FR-P1 (ADR-0027): the app lock, off by default. */
    val appLock: AppLockSettings = AppLockSettings(),
    /** Whether the phone could ask for a credential; with none the lock cannot be turned on. */
    val lockCapability: DeviceLockCapability = DeviceLockCapability.AVAILABLE,
)

/** What the confirmation shows (ADR-0021): the settings asked for, and how many messages they would delete now. */
data class AutoCleanConfirmation(
    val settings: AutoCleanSettings,
    val count: AutoClean.Count,
)

/** What the user can do in Settings; events go up (docs/03 §2). */
sealed interface SettingsEvent {
    /** Out of Settings. Navigation is the route's job, not the ViewModel's. */
    data object Back : SettingsEvent

    /**
     * Light, dark or follow the system (FR-U1). Choosing the one already chosen
     * is not filtered out here: it rewrites the same value and changes nothing
     * anybody can see, and a screen that decided which taps were worth passing
     * on would be holding state the store already holds.
     */

    data class ChooseTheme(
        val theme: ThemePreference,
    ) : SettingsEvent

    /** Out of Settings to the Backup screen (FR-B1, step 2.7a). */
    data object OpenBackup : SettingsEvent

    /** FR-S11: the switch for masking one-time codes during a call. */
    data class ChooseMaskOtp(
        val enabled: Boolean,
    ) : SettingsEvent

    /** FR-S8: a change to a switch or an N. Stored at once if it can only delete less; otherwise confirmed first. */
    data class ChooseAutoClean(
        val settings: AutoCleanSettings,
    ) : SettingsEvent

    /** The user has seen the count and agrees. */
    data object ConfirmAutoClean : SettingsEvent

    /** The user has seen the count and does not. Nothing was changed. */
    data object CancelAutoClean : SettingsEvent

    /** FR-P1: the switch or the grace period of the app lock (ADR-0027). */
    data class ChooseAppLock(
        val settings: AppLockSettings,
    ) : SettingsEvent
}
