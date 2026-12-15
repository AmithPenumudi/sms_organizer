package app.smsorganizer.feature.settings

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.smsorganizer.core.domain.AutoClean
import app.smsorganizer.core.domain.DeviceLockCapability
import app.smsorganizer.core.domain.LockCapability
import app.smsorganizer.core.domain.SettingsRepository
import app.smsorganizer.core.model.AppLockSettings
import app.smsorganizer.core.model.AutoCleanSettings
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
class SettingsViewModel(
    private val settings: SettingsRepository,
    /** The count a change would delete now (`AutoClean.preview`), asked before one that enlarges the set is made. */
    private val previewAutoClean: suspend (AutoCleanSettings) -> AutoClean.Count,
    /**
     * FR-P1: whether the phone can ask for a credential, asked when the lock is switched on and when the screen
     * returns.
     */
    private val lockCapability: LockCapability,
) : ViewModel() {
    private val capability = MutableStateFlow(lockCapability.check())
    private val confirming = MutableStateFlow<AutoCleanConfirmation?>(null)
    private val checkFailed = MutableStateFlow(false)

    val uiState: StateFlow<SettingsUiState> =
        combine(
            settings.theme,
            settings.maskOtpDuringCall,
            settings.autoClean,
            combine(confirming, checkFailed, ::Pair),
            combine(settings.appLock, capability, ::Pair),
        ) { theme, mask, clean, (asking, failed), (lock, canLock) ->
            SettingsUiState(
                theme = theme,
                maskOtpDuringCall = mask,
                autoClean = clean,
                confirming = asking,
                autoCleanCheckFailed = failed,
                appLock = lock,
                lockCapability = canLock,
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
            if (!current.isEnlargedBy(next)) {
                settings.setAutoClean(next)
                return@launch
            }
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
    }

    /** The user has seen the count: the change is stored. */
    fun onConfirmAutoClean() {
        val asked = confirming.value ?: return
        confirming.value = null
        viewModelScope.launch { settings.setAutoClean(asked.settings) }
    }

    /** The user has seen the count and declined: nothing was changed. */
    fun onCancelAutoClean() {
        confirming.value = null
    }

    /** Remembers the FR-S11 switch. */
    fun onChooseMaskOtp(enabled: Boolean) {
        viewModelScope.launch { settings.setMaskOtpDuringCall(enabled) }
    }

    /** Re-reads whether the phone has a screen lock: the user may have been to set one. */
    fun onRefreshLockCapability() {
        capability.value = lockCapability.check()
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
