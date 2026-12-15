package app.smsorganizer.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import app.smsorganizer.core.domain.BackupCipher
import app.smsorganizer.core.domain.BackupDestination
import app.smsorganizer.core.domain.BackupSource
import app.smsorganizer.core.domain.ExportMessages
import app.smsorganizer.core.domain.ExportResult
import app.smsorganizer.core.domain.ImportMessages
import app.smsorganizer.core.domain.ImportProgress
import app.smsorganizer.core.domain.ImportResult
import app.smsorganizer.core.domain.PassphrasePolicy
import app.smsorganizer.core.domain.PassphraseProblem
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

    /** The passphrase dialog for an encrypted export is on screen; [problem] is why the last entry was refused. */
    data class ExportPassphrase(
        val problem: PassphraseProblem?,
    ) : BackupPhase

    /** The passphrase was accepted: the screen should open the picker for an encrypted file (ADR-0026). */
    data object ChoosingEncryptedFile : BackupPhase

    /** The chosen file is encrypted: the screen asks for its passphrase. [source] is the file to import. */
    data class ImportPassphrase(
        val source: BackupSource,
    ) : BackupPhase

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
    private val cipher: BackupCipher,
    /** Where the file is read, parsed and written: **never the main thread** (see [onFileChosen]). */
    private val io: CoroutineDispatcher = Dispatchers.IO,
) : ViewModel() {
    private val state = MutableStateFlow(BackupUiState())
    val uiState: StateFlow<BackupUiState> = state.asStateFlow()
    private var job: Job? = null

    /** The passphrase for the export being set up: held from the dialog to the picker, **zeroed once it is used**. */
    private var pendingPassphrase: CharArray? = null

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

    /** The warning's other answer: protect the file with a passphrase instead (FR-B4). */
    fun onUsePassphrase() {
        if (state.value.phase is BackupPhase.Warning) state.value = BackupUiState(BackupPhase.ExportPassphrase(null))
    }

    /**
     * Both entries of the new passphrase. **Both arrays are the caller's to hand over**: they are zeroed here, the
     * first one after it has been used (or refused). A refused entry leaves the dialog up with the reason.
     */
    fun onPassphraseSubmitted(
        first: CharArray,
        second: CharArray,
    ) {
        val problem = PassphrasePolicy.check(first, second)
        second.fill(NUL)
        if (state.value.phase !is BackupPhase.ExportPassphrase || problem != null) {
            first.fill(NUL)
            if (state.value.phase is BackupPhase.ExportPassphrase) {
                state.value = BackupUiState(BackupPhase.ExportPassphrase(problem))
            }
            return
        }
        wipePendingPassphrase()
        pendingPassphrase = first
        state.value = BackupUiState(BackupPhase.ChoosingEncryptedFile)
    }

    fun onPassphraseCancelled() {
        wipePendingPassphrase()
        state.value = BackupUiState(BackupPhase.Idle)
    }

    /** As [onPickerOpened], for the encrypted file's picker. */
    fun onEncryptedPickerOpened() {
        if (state.value.phase is BackupPhase.ChoosingEncryptedFile) state.value = BackupUiState(BackupPhase.Idle)
    }

    private fun wipePendingPassphrase() {
        pendingPassphrase?.fill(NUL)
        pendingPassphrase = null
    }

    override fun onCleared() {
        wipePendingPassphrase()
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
        wipePendingPassphrase()
        state.value = BackupUiState(BackupPhase.Idle)
    }

    /**
     * The user chose where to save it. **The export runs on [io]**: the provider's pages are read off the main thread
     * already, but the XML is serialised and the file written by the caller, and a viewModelScope job runs on Main.
     */
    fun onFileChosen(destination: BackupDestination) {
        if (job?.isActive == true) return
        val passphrase = pendingPassphrase
        pendingPassphrase = null
        val target = if (passphrase == null) destination else cipher.encrypting(destination, passphrase)
        state.value = BackupUiState(BackupPhase.Exporting(0, 0))
        job =
            viewModelScope.launch {
                val result =
                    withContext(io) {
                        exportMessages(target) { done, total ->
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

    /**
     * The user chose the file to import. A file that starts with the encrypted format's magic is asked for its
     * passphrase first; **any other file goes to the XML reader as it always did**, so a plain file is never offered
     * one.
     */
    fun onImportFileChosen(source: BackupSource) {
        if (job?.isActive == true) return
        state.value = BackupUiState(BackupPhase.Importing(ImportProgress.Validating))
        job =
            viewModelScope.launch {
                // A file that cannot be opened is not "encrypted": the import reports why it cannot be read.
                val encrypted = withContext(io) { runCatching { cipher.isEncrypted(source) }.getOrDefault(false) }
                if (encrypted) {
                    state.value = BackupUiState(BackupPhase.ImportPassphrase(source))
                } else {
                    runImport(source)
                }
            }
    }

    /** The passphrase for the encrypted file the user chose. Handed over: zeroed once the key is derived. */
    fun onImportPassphrase(passphrase: CharArray) {
        val phase = state.value.phase
        if (phase !is BackupPhase.ImportPassphrase || job?.isActive == true) {
            passphrase.fill(NUL)
            return
        }
        state.value = BackupUiState(BackupPhase.Importing(ImportProgress.Validating))
        job = viewModelScope.launch { runImport(cipher.decrypting(phase.source, passphrase)) }
    }

    fun onImportPassphraseCancelled() {
        if (state.value.phase is BackupPhase.ImportPassphrase) state.value = BackupUiState(BackupPhase.Idle)
    }

    private suspend fun runImport(source: BackupSource) {
        val result =
            withContext(io) {
                importMessages(source) { progress -> state.value = BackupUiState(BackupPhase.Importing(progress)) }
            }
        val cleaning = result is ImportResult.Done && autoCleanOn()
        state.value = BackupUiState(BackupPhase.ImportFinished(result, cleaning))
    }

    private fun busy() = state.value.phase.let { it is BackupPhase.Exporting || it is BackupPhase.Importing }

    private companion object {
        const val NUL = '\u0000'
    }
}
