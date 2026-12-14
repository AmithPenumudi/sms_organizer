package app.smsorganizer.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.smsorganizer.core.domain.SettingsRepository
import app.smsorganizer.core.model.ThemePreference
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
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
) : ViewModel() {
    val uiState: StateFlow<SettingsUiState> =
        combine(settings.theme, settings.maskOtpDuringCall) { theme, mask ->
            SettingsUiState(theme = theme, maskOtpDuringCall = mask)
        }.stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(SUBSCRIPTION_GRACE_MS),
            initialValue = SettingsUiState(),
        )

    /** Remembers [theme] (FR-U1). The store is what tells the screen it took. */
    fun onChooseTheme(theme: ThemePreference) {
        viewModelScope.launch { settings.setTheme(theme) }
    }

    /** Remembers the FR-S11 switch. */
    fun onChooseMaskOtp(enabled: Boolean) {
        viewModelScope.launch { settings.setMaskOtpDuringCall(enabled) }
    }

    private companion object {
        const val SUBSCRIPTION_GRACE_MS = 5_000L
    }
}
