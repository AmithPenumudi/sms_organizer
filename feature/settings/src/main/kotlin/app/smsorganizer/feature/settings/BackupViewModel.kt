package app.smsorganizer.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.smsorganizer.core.domain.BackupDestination
import app.smsorganizer.core.domain.ExportMessages
import app.smsorganizer.core.domain.ExportResult
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Where the Backup screen is (FR-B1, FR-B4, step 2.7a). */
sealed interface BackupPhase {
    data object Idle : BackupPhase

    /** The plain-export warning is on screen. **The picker is not opened until it is answered** (FR-B4). */
    data object Warning : BackupPhase

    /** The warning was accepted and the screen should open the file picker. Cleared by
     * [BackupViewModel.onPickerOpened]. */
    data object ChoosingFile : BackupPhase

    data class Exporting(
        val done: Int,
        val total: Int,
    ) : BackupPhase

    data class Finished(
        val result: ExportResult,
    ) : BackupPhase
}

data class BackupUiState(
    val phase: BackupPhase = BackupPhase.Idle,
)

/**
 * The Backup screen's state (FR-B1, FR-B4, step 2.7a): warn, choose a file, export with progress, say what happened.
 *
 * The export runs in [viewModelScope], so **leaving the screen cancels it and removes the half-written file**
 * (`ExportMessages` discards on cancellation). A backup that quietly goes on in the background after the user has
 * left, and that they cannot see fail, is worse than one they have to wait for.
 */
class BackupViewModel(
    private val exportMessages: ExportMessages,
) : ViewModel() {
    private val state = MutableStateFlow(BackupUiState())
    val uiState: StateFlow<BackupUiState> = state.asStateFlow()
    private var job: Job? = null

    /** Export was asked for: say what the file will be before any file exists. */
    fun onExportRequested() {
        if (state.value.phase is BackupPhase.Exporting) return
        state.value = BackupUiState(BackupPhase.Warning)
    }

    /** The warning was accepted: the screen opens the picker. */
    fun onWarningAccepted() {
        state.value = BackupUiState(BackupPhase.ChoosingFile)
    }

    fun onWarningDeclined() {
        state.value = BackupUiState(BackupPhase.Idle)
    }

    /**
     * The screen has opened the picker. **Cleared at once**, so that a rotation while the picker is up does not find
     * the phase still `ChoosingFile` and open a second picker on top of the first.
     */
    fun onPickerOpened() {
        if (state.value.phase is BackupPhase.ChoosingFile) state.value = BackupUiState(BackupPhase.Idle)
    }

    /** The picker returned without a file. */
    fun onPickerCancelled() {
        state.value = BackupUiState(BackupPhase.Idle)
    }

    /** The user chose where to save it. */
    fun onFileChosen(destination: BackupDestination) {
        if (job?.isActive == true) return
        state.value = BackupUiState(BackupPhase.Exporting(0, 0))
        job =
            viewModelScope.launch {
                val result =
                    exportMessages(destination) { done, total ->
                        state.update { BackupUiState(BackupPhase.Exporting(done, total)) }
                    }
                state.value = BackupUiState(BackupPhase.Finished(result))
            }
    }

    fun onDismissed() {
        if (state.value.phase is BackupPhase.Finished) state.value = BackupUiState(BackupPhase.Idle)
    }
}
