package app.smsorganizer.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.smsorganizer.core.domain.BackupDestination
import app.smsorganizer.core.domain.BackupSource
import app.smsorganizer.core.domain.ExportMessages
import app.smsorganizer.core.domain.ExportResult
import app.smsorganizer.core.domain.ImportMessages
import app.smsorganizer.core.domain.ImportProgress
import app.smsorganizer.core.domain.ImportResult
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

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

    /** Import was asked for and the app holds the role: the screen should open the file picker (step 2.7b). */
    data object ChoosingImportFile : BackupPhase

    data class Importing(
        val progress: ImportProgress,
    ) : BackupPhase

    /** [autoCleanOn]: so the result can say that old promotional messages will be cleaned again (ADR-0025). */
    data class ImportFinished(
        val result: ImportResult,
        val autoCleanOn: Boolean,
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
@Suppress("TooManyFunctions")
class BackupViewModel(
    private val exportMessages: ExportMessages,
    private val importMessages: ImportMessages,
    private val isDefaultSmsApp: () -> Boolean,
    private val autoCleanOn: suspend () -> Boolean,
    /** Where the file is read, parsed and written: **never the main thread** (see [onFileChosen]). */
    private val io: CoroutineDispatcher = Dispatchers.IO,
) : ViewModel() {
    private val state = MutableStateFlow(BackupUiState())
    val uiState: StateFlow<BackupUiState> = state.asStateFlow()
    private var job: Job? = null

    /** Export was asked for: say what the file will be before any file exists. */
    fun onExportRequested() {
        if (busy()) return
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

    /**
     * The user chose where to save it. **The export runs on [io]**: the provider's pages are read off the main thread
     * already, but the XML is serialised and the file written by the caller, and a viewModelScope job runs on Main.
     */
    fun onFileChosen(destination: BackupDestination) {
        if (job?.isActive == true) return
        state.value = BackupUiState(BackupPhase.Exporting(0, 0))
        job =
            viewModelScope.launch {
                val result =
                    withContext(io) {
                        exportMessages(destination) { done, total ->
                            state.update { BackupUiState(BackupPhase.Exporting(done, total)) }
                        }
                    }
                state.value = BackupUiState(BackupPhase.Finished(result))
            }
    }

    fun onDismissed() {
        val phase = state.value.phase
        if (phase is BackupPhase.Finished ||
            phase is BackupPhase.ImportFinished
        ) {
            state.value = BackupUiState(BackupPhase.Idle)
        }
    }

    /**
     * Import was asked for. **Without the role nothing is opened**: the answer is the plain explanation, before a
     * file is even chosen (FR-M13, TC-BAK-05).
     */
    fun onImportRequested() {
        if (busy()) return
        state.value =
            if (isDefaultSmsApp()) {
                BackupUiState(BackupPhase.ChoosingImportFile)
            } else {
                BackupUiState(BackupPhase.ImportFinished(ImportResult.NotDefaultApp, autoCleanOn = false))
            }
    }

    /** The screen has opened the import picker; cleared at once for the reason [onPickerOpened] gives. */
    fun onImportPickerOpened() {
        if (state.value.phase is BackupPhase.ChoosingImportFile) state.value = BackupUiState(BackupPhase.Idle)
    }

    /** The user chose the file to import. */
    fun onImportFileChosen(source: BackupSource) {
        if (job?.isActive == true) return
        state.value = BackupUiState(BackupPhase.Importing(ImportProgress.Validating))
        job =
            viewModelScope.launch {
                val result =
                    withContext(io) {
                        importMessages(source) { progress ->
                            state.value = BackupUiState(BackupPhase.Importing(progress))
                        }
                    }
                val cleaning = result is ImportResult.Done && autoCleanOn()
                state.value = BackupUiState(BackupPhase.ImportFinished(result, cleaning))
            }
    }

    private fun busy() = state.value.phase.let { it is BackupPhase.Exporting || it is BackupPhase.Importing }
}
