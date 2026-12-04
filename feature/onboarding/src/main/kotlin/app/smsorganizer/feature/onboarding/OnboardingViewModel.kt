package app.smsorganizer.feature.onboarding

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.smsorganizer.core.domain.DefaultSmsAppRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update

/**
 * Holds the onboarding screen's state (docs/03 §2). It knows nothing about
 * `RoleManager` or intents: it only asks [DefaultSmsAppRepository] whether the
 * role is held, and the composition root launches the request (docs/03 §1 --
 * a feature may not see `core:telephony`).
 */
class OnboardingViewModel(
    private val defaultSmsAppRepository: DefaultSmsAppRepository,
) : ViewModel() {
    private val mutableUiState =
        MutableStateFlow(
            OnboardingUiState(
                isDefaultSmsApp = defaultSmsAppRepository.isDefaultSmsApp(),
                isSmsRoleAvailable = defaultSmsAppRepository.isSmsRoleAvailable(),
            ),
        )
    val uiState: StateFlow<OnboardingUiState> = mutableUiState.asStateFlow()

    init {
        // FR-M13: the broadcast is what makes read-only mode flip while a screen
        // is open, including when the user hands the role to another app from
        // Settings.
        defaultSmsAppRepository
            .observeIsDefaultSmsApp()
            .onEach { isDefault -> mutableUiState.update { it.copy(isDefaultSmsApp = isDefault) } }
            .launchIn(viewModelScope)
    }

    /**
     * Re-reads the role on resume, which docs/02 §4.5 asks for in addition to
     * the broadcast: the user can change the default SMS app while this screen
     * is in the background, and coming back from the role dialog is itself a
     * resume.
     */
    fun refresh() {
        mutableUiState.update {
            it.copy(isDefaultSmsApp = defaultSmsAppRepository.isDefaultSmsApp())
        }
    }
}
