package app.smsorganizer.feature.settings

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.smsorganizer.core.domain.AutoClean
import app.smsorganizer.core.domain.DeviceLockCapability
import app.smsorganizer.core.domain.LockCapability
import app.smsorganizer.core.domain.NotificationCapability
import app.smsorganizer.core.domain.SettingsRepository
import app.smsorganizer.core.model.AppLockSettings
import app.smsorganizer.core.model.AutoCleanSettings
import app.smsorganizer.core.model.MessageChannelId
import app.smsorganizer.core.model.ThemePreference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * Holds the Settings screen's state (docs/03 §2, step 1.8).
 *
 * It knows nothing about DataStore: [SettingsRepository] is an interface in
 * `core:domain` and the file is in `core:datastore`, which a feature may not see
 * (docs/03 §1).
 *
 * **Nothing is kept here about what the user just tapped.** The radio that is
 * filled is the one the store emitted, not the one that was pressed, so a write
 * that failed would leave the screen showing what is really stored rather than
 * what was asked for -- and the theme the user is looking at comes from that same
 * flow, so the screen and the colours cannot disagree (**TC-THEME-01**).
 *
 * `WhileSubscribed` with the five-second grace period docs/03 §3.3 specifies, as
 * the inbox and the Blocked folder have, so a rotation does not tear the
 * collection down and start it again.
 */
@Suppress("TooManyFunctions") // One function per thing the screen can ask; see SettingsEvent.
class SettingsViewModel(
    private val settings: SettingsRepository,
    /** The count a change would delete now (`AutoClean.preview`), asked before one that enlarges the set is made. */
    private val previewAutoClean: suspend (AutoCleanSettings) -> AutoClean.Count,
    /**
     * FR-P1: whether the phone can ask for a credential, asked when the lock is switched on and when the screen
     * returns.
     */
    private val lockCapability: LockCapability,
    /**
     * FR-S12: what Android itself allows, asked when the screen opens and again every time it
     * comes back -- the user may have gone to Android's settings to unblock a channel, and a
     * cached answer would have this screen describing the world as it was when it opened
     * (ADR-0041).
     */
    private val notificationCapability: NotificationCapability,
    /** Step 2.16: whether contacts access is granted, without which auto-clean does not run. */
    private val contactsAccess: () -> Boolean,
) : ViewModel() {
    private val contacts = MutableStateFlow(contactsAccess())
    private val capability = MutableStateFlow(lockCapability.check())
    private val notifications = MutableStateFlow(notificationCapability.check())
    private val confirming = MutableStateFlow<AutoCleanConfirmation?>(null)
    private val checkFailed = MutableStateFlow(false)

    val uiState: StateFlow<SettingsUiState> =
        combine(
            // Grouped into four, because `combine` goes no wider and step 2.10 brought the number
            // of sources to seven. The grouping is arbitrary and means nothing.
            combine(settings.theme, settings.maskOtpDuringCall, settings.autoClean, ::Triple),
            combine(confirming, checkFailed, contacts, ::Triple),
            combine(settings.appLock, capability, ::Pair),
            combine(settings.disabledChannels, notifications, ::Pair),
        ) { (theme, mask, clean), (asking, failed, known), (lock, canLock), (disabled, system) ->
            SettingsUiState(
                theme = theme,
                maskOtpDuringCall = mask,
                autoClean = clean,
                confirming = asking,
                autoCleanCheckFailed = failed,
                canReadContacts = known,
                appLock = lock,
                lockCapability = canLock,
                disabledChannels = disabled,
                systemNotifications = system,
            )
        }.stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(SUBSCRIPTION_GRACE_MS),
            initialValue = SettingsUiState(),
        )

    /** Remembers [theme] (FR-U1). The store is what tells the screen it took. */
    fun onChooseTheme(theme: ThemePreference) {
        viewModelScope.launch { settings.setTheme(theme) }
    }

    /**
     * FR-S8 (ADR-0021). A change that can only shrink what is deleted (N up, a switch off)
     * is stored at once. One that can enlarge it (a switch on, N down) first asks how many
     * messages it would delete **now** and waits for the user to confirm; if that count
     * cannot be worked out, nothing is changed and the screen says so, because a cleaner
     * switched on without its number having been seen is the one thing this is not.
     */
    fun onChooseAutoClean(next: AutoCleanSettings) {
        viewModelScope.launch {
            val current = settings.autoClean.first()
            checkFailed.value = false
            // Without contacts nothing runs and no count can be made, so a switch going off is just stored.
            val offWithoutContacts = next.turnsOneOff(current) && !contactsAccess()
            if (offWithoutContacts || !current.isEnlargedBy(next)) {
                settings.setAutoClean(next)
                return@launch
            }
            ask(next)
        }
    }

    /** A switch on since before Blocked was cleaned: its count, on request (step 2.17). */
    fun onReviewBlockedClean() {
        viewModelScope.launch {
            checkFailed.value = false
            ask(settings.autoClean.first())
        }
    }

    /** Puts the count of what [next] would delete in front of the user; nothing is stored. */
    private suspend fun ask(next: AutoCleanSettings) {
        try {
            confirming.value = AutoCleanConfirmation(next.coerced(), previewAutoClean(next))
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (
            @Suppress("TooGenericExceptionCaught") failure: Exception,
        ) {
            Log.w(TAG, "auto-clean preview failed", failure)
            checkFailed.value = true
        }
    }

    /** The user has seen the count: the change is stored. */
    fun onConfirmAutoClean() {
        val asked = confirming.value ?: return
        confirming.value = null
        // The dialog carried the Blocked count, so it has now been seen.
        viewModelScope.launch { settings.setAutoClean(asked.settings.copy(blockedCountSeen = true)) }
    }

    /** The user has seen the count and declined: nothing was changed. */
    fun onCancelAutoClean() {
        confirming.value = null
    }

    /** Remembers the FR-S11 switch. */
    fun onChooseMaskOtp(enabled: Boolean) {
        viewModelScope.launch { settings.setMaskOtpDuringCall(enabled) }
    }

    /** Re-reads contacts access: the user may have been to Android's settings to grant or revoke it. */
    fun onRefreshContactsAccess() {
        contacts.value = contactsAccess()
    }

    /** Re-reads whether the phone has a screen lock: the user may have been to set one. */
    fun onRefreshLockCapability() {
        capability.value = lockCapability.check()
    }

    /**
     * Re-reads what Android allows (FR-S12): the user may have been to its settings to turn a
     * channel, or the app's notifications, back on. Separate from [onRefreshLockCapability]
     * rather than folded in with it, so that a test of one is not also exercising the other.
     */
    fun onRefreshNotificationCapability() {
        notifications.value = notificationCapability.check()
    }

    /**
     * FR-S12: switches one channel's notifications on or off. The store is what tells the screen
     * it took, as it is for every other preference here.
     *
     * Nothing is checked against the system's state first. A channel Android blocks cannot be
     * tapped on this screen, and if it somehow were, storing the preference is still right: the
     * user's wish is recorded and takes effect the moment Android stops blocking it.
     */
    fun onChooseChannelEnabled(
        channel: MessageChannelId,
        enabled: Boolean,
    ) {
        viewModelScope.launch { settings.setChannelEnabled(channel, enabled) }
    }

    /**
     * FR-P1 (ADR-0027). Turning the lock **on** is refused while the phone cannot ask for a credential:
     * a lock nobody can answer is a lockout. Everything else, off and a new grace period included, is stored.
     */
    fun onChooseAppLock(next: AppLockSettings) {
        viewModelScope.launch {
            val now = lockCapability.check()
            capability.value = now
            val turningOn = next.enabled && !settings.appLock.first().enabled
            if (turningOn && now != DeviceLockCapability.AVAILABLE) return@launch
            settings.setAppLock(next)
        }
    }

    private companion object {
        const val TAG = "SmsOrg/Ui"
        const val SUBSCRIPTION_GRACE_MS = 5_000L
    }
}

private fun AutoCleanSettings.turnsOneOff(from: AutoCleanSettings) =
    this == from.copy(otpEnabled = false) || this == from.copy(promoEnabled = false)
