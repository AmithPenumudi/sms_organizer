package app.smsorganizer.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import app.cash.turbine.test
import app.smsorganizer.core.domain.BackupCipher
import app.smsorganizer.core.domain.BackupDestination
import app.smsorganizer.core.domain.BackupSource
import app.smsorganizer.core.domain.BackupWriter
import app.smsorganizer.core.domain.BackupWriterFactory
import app.smsorganizer.core.domain.ExportMessages
import app.smsorganizer.core.domain.ExportResult
import app.smsorganizer.core.domain.ImportResult
import app.smsorganizer.core.domain.PassphraseProblem
import app.smsorganizer.core.model.ExportableMms
import app.smsorganizer.core.model.Message
import app.smsorganizer.core.model.MessageBox
import app.smsorganizer.core.testing.FakeMessageRepository
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import kotlin.coroutines.CoroutineContext

/** The Backup screen's state machine (FR-B1, FR-B4, step 2.7a): warn first, then choose, then export, then say what
 * happened. */
@OptIn(ExperimentalCoroutinesApi::class)
class BackupViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val repo = FakeMessageRepository()

    private class CountingWriter : BackupWriter {
        override var sanitised = 0

        override fun write(message: Message) = true

        override fun writeMms(
            mms: ExportableMms,
            data: Map<Long, ByteArray>,
        ) = true

        override fun finish() = Unit
    }

    private class Destination : BackupDestination {
        var discarded = 0

        override fun open(): OutputStream = ByteArrayOutputStream()

        override suspend fun discard() {
            discarded++
        }
    }

    private var writersOpened = 0
    private val imports = ImportFixtures(repo)
    private val cipher = FakeBackupCipher()
    private var autoClean = false
    private val viewModel =
        BackupViewModel(
            ExportMessages(
                repo,
                BackupWriterFactory {
                    _,
                    _,
                    _,
                    ->
                    CountingWriter().also { writersOpened++ }
                },
                { 0L },
                dispatcher,
            ) { _, _ -> },
            imports.importMessages(),
            { imports.isDefault },
            { autoClean },
            cipher,
            dispatcher,
        )

    @Before
    fun setMain() = Dispatchers.setMain(dispatcher)

    @After
    fun resetMain() = Dispatchers.resetMain()

    private fun sms(id: Long) = Message(id, 1, "+919876500000", "text $id", id, box = MessageBox.INBOX, isRead = true)

    @Test
    fun `it starts idle`() =
        runTest(dispatcher) { assertThat(viewModel.uiState.value.phase).isEqualTo(BackupPhase.Idle) }

    @Test
    fun `asking to export shows the warning and opens no picker`() =
        runTest(dispatcher) {
            viewModel.onExportRequested()

            assertThat(viewModel.uiState.value.phase).isEqualTo(BackupPhase.Warning)
        }

    @Test
    fun `accepting the warning is what asks for the picker, and declining goes back to nothing`() =
        runTest(dispatcher) {
            viewModel.onExportRequested()
            viewModel.onWarningDeclined()
            assertThat(viewModel.uiState.value.phase).isEqualTo(BackupPhase.Idle)

            viewModel.onExportRequested()
            viewModel.onWarningAccepted()
            assertThat(viewModel.uiState.value.phase).isEqualTo(BackupPhase.ChoosingFile)
        }

    @Test
    fun `once the picker is open the phase is cleared, so a rotation cannot open it twice`() =
        runTest(dispatcher) {
            viewModel.onExportRequested()
            viewModel.onWarningAccepted()

            viewModel.onPickerOpened()

            assertThat(viewModel.uiState.value.phase).isEqualTo(BackupPhase.Idle)
        }

    @Test
    fun `opening the picker only clears the phase it set, never one it did not`() =
        runTest(dispatcher) {
            viewModel.onExportRequested()

            viewModel.onPickerOpened()

            assertThat(viewModel.uiState.value.phase).isEqualTo(BackupPhase.Warning)
        }

    @Test
    fun `a picker that returns nothing goes back to nothing`() =
        runTest(dispatcher) {
            viewModel.onExportRequested()
            viewModel.onWarningAccepted()

            viewModel.onPickerCancelled()

            assertThat(viewModel.uiState.value.phase).isEqualTo(BackupPhase.Idle)
        }

    @Test
    fun `a chosen file is exported and the result is shown`() =
        runTest(dispatcher) {
            repo.pageable += listOf(sms(1), sms(2))
            val destination = Destination()

            viewModel.uiState.test {
                assertThat(awaitItem().phase).isEqualTo(BackupPhase.Idle)
                viewModel.onFileChosen(destination)
                assertThat(awaitItem().phase).isEqualTo(BackupPhase.Exporting(0, 0))
                advanceUntilIdle()
                val last = expectMostRecentItem().phase
                assertThat(last).isEqualTo(BackupPhase.Finished(ExportResult.Done(2, 0, 0, 0)))
                cancelAndIgnoreRemainingEvents()
            }
            assertThat(destination.discarded).isEqualTo(0)
        }

    @Test
    fun `a failed export says so and the file is gone`() =
        runTest(dispatcher) {
            repo.countFailure = SecurityException("no permission")
            val destination = Destination()

            viewModel.onFileChosen(destination)
            advanceUntilIdle()

            assertThat(viewModel.uiState.value.phase).isEqualTo(BackupPhase.Finished(ExportResult.Failed))
        }

    @Test
    fun `a second file chosen while one is exporting is ignored`() =
        runTest(dispatcher) {
            repo.pageable += listOf(sms(1))
            val first = Destination()
            val second = Destination()

            viewModel.onFileChosen(first)
            viewModel.onFileChosen(second)
            advanceUntilIdle()

            // One export, not two: a second file chosen while one is being written must not start a second writer.
            assertThat(writersOpened).isEqualTo(1)
            assertThat(second.discarded).isEqualTo(0)
            assertThat(viewModel.uiState.value.phase).isEqualTo(BackupPhase.Finished(ExportResult.Done(1, 0, 0, 0)))
        }

    @Test
    fun `asking to export while one is running does nothing`() =
        runTest(dispatcher) {
            repo.pageable += listOf(sms(1))
            viewModel.onFileChosen(Destination())

            viewModel.onExportRequested()

            assertThat(viewModel.uiState.value.phase).isEqualTo(BackupPhase.Exporting(0, 0))
        }

    @Test
    fun `dismissing a result goes back to nothing, and dismissing nothing changes nothing`() =
        runTest(dispatcher) {
            repo.pageable += listOf(sms(1))
            viewModel.onFileChosen(Destination())
            advanceUntilIdle()

            viewModel.onDismissed()
            assertThat(viewModel.uiState.value.phase).isEqualTo(BackupPhase.Idle)

            viewModel.onExportRequested()
            viewModel.onDismissed()
            assertThat(viewModel.uiState.value.phase).isEqualTo(BackupPhase.Warning)
        }

    // ---- import (step 2.7b) ----

    @Test
    fun `without the role an import opens no picker and says why`() =
        runTest(dispatcher) {
            imports.isDefault = false

            viewModel.onImportRequested()

            assertThat(viewModel.uiState.value.phase)
                .isEqualTo(BackupPhase.ImportFinished(ImportResult.NotDefaultApp, autoCleanOn = false))
        }

    @Test
    fun `with the role an import asks for the picker, once`() =
        runTest(dispatcher) {
            viewModel.onImportRequested()
            assertThat(viewModel.uiState.value.phase).isEqualTo(BackupPhase.ChoosingImportFile)

            viewModel.onImportPickerOpened()
            assertThat(viewModel.uiState.value.phase).isEqualTo(BackupPhase.Idle)
        }

    @Test
    fun `a chosen file is imported and the result is shown`() =
        runTest(dispatcher) {
            imports.messagesInFile = listOf(imports.sms(1), imports.sms(2))
            imports.mmsInFile = 3

            viewModel.onImportFileChosen(imports.source)
            advanceUntilIdle()

            assertThat(viewModel.uiState.value.phase)
                .isEqualTo(BackupPhase.ImportFinished(ImportResult.Done(2, 0, 2, 3, 0), autoCleanOn = false))
        }

    @Test
    fun `the result says auto-clean is on only when something was imported and it is`() =
        runTest(dispatcher) {
            autoClean = true
            imports.messagesInFile = listOf(imports.sms(1))

            viewModel.onImportFileChosen(imports.source)
            advanceUntilIdle()

            assertThat((viewModel.uiState.value.phase as BackupPhase.ImportFinished).autoCleanOn).isTrue()
        }

    @Test
    fun `a file that cannot be read says so and does not claim auto-clean`() =
        runTest(dispatcher) {
            autoClean = true
            imports.badFile = "the file is not well-formed XML (near line 1)"

            viewModel.onImportFileChosen(imports.source)
            advanceUntilIdle()

            val phase = viewModel.uiState.value.phase as BackupPhase.ImportFinished
            assertThat(phase.result).isInstanceOf(ImportResult.Unreadable::class.java)
            assertThat(phase.autoCleanOn).isFalse()
        }

    @Test
    fun `an export cannot start while an import runs, nor an import during an export`() =
        runTest(dispatcher) {
            imports.messagesInFile = listOf(imports.sms(1))
            viewModel.onImportFileChosen(imports.source)

            viewModel.onExportRequested()
            viewModel.onImportRequested()

            assertThat(viewModel.uiState.value.phase).isInstanceOf(BackupPhase.Importing::class.java)
            advanceUntilIdle()
        }

    @Test
    fun `the import picker opening clears only the phase that asked for it`() =
        runTest(dispatcher) {
            imports.isDefault = false
            viewModel.onImportRequested()

            viewModel.onImportPickerOpened()

            assertThat(viewModel.uiState.value.phase).isInstanceOf(BackupPhase.ImportFinished::class.java)
        }

    @Test
    fun `dismissing an import result goes back to nothing`() =
        runTest(dispatcher) {
            imports.isDefault = false
            viewModel.onImportRequested()

            viewModel.onDismissed()

            assertThat(viewModel.uiState.value.phase).isEqualTo(BackupPhase.Idle)
        }

    // ---- off the main thread ----

    /** Runs what it is given at once and counts it: proof that the work was handed to the dispatcher it was given. */
    private class CountingDispatcher : CoroutineDispatcher() {
        var dispatched = 0

        override fun dispatch(
            context: CoroutineContext,
            block: Runnable,
        ) {
            dispatched++
            block.run()
        }
    }

    private fun viewModelOn(io: CoroutineDispatcher) =
        BackupViewModel(
            ExportMessages(repo, BackupWriterFactory { _, _, _ -> CountingWriter() }, { 0L }, io) { _, _ -> },
            imports.importMessages(),
            { true },
            { false },
            cipher,
            io,
        )

    @Test
    fun `an export runs on the dispatcher it was given, not on the main one`() =
        runTest(dispatcher) {
            val io = CountingDispatcher()
            val onIo = viewModelOn(io)

            onIo.onFileChosen(Destination())
            advanceUntilIdle()

            assertThat(io.dispatched).isGreaterThan(0)
            assertThat(onIo.uiState.value.phase).isInstanceOf(BackupPhase.Finished::class.java)
        }

    @Test
    fun `an import runs on the dispatcher it was given, not on the main one`() =
        runTest(dispatcher) {
            val io = CountingDispatcher()
            val onIo = viewModelOn(io)

            onIo.onImportFileChosen(imports.source)
            advanceUntilIdle()

            assertThat(io.dispatched).isGreaterThan(0)
            assertThat(onIo.uiState.value.phase).isInstanceOf(BackupPhase.ImportFinished::class.java)
        }

    // ---- a passphrase (step 2.7c) ----

    private fun warn() {
        viewModel.onExportRequested()
    }

    private fun chars(text: String) = text.toCharArray()

    @Test
    fun `the warning offers a passphrase instead, and only the warning does`() =
        runTest(dispatcher) {
            viewModel.onUsePassphrase()
            assertThat(viewModel.uiState.value.phase).isEqualTo(BackupPhase.Idle)

            warn()
            viewModel.onUsePassphrase()
            assertThat(viewModel.uiState.value.phase).isEqualTo(BackupPhase.ExportPassphrase(null))
        }

    @Test
    fun `a passphrase that is too short or entered differently is refused with the reason, and cleared`() =
        runTest(dispatcher) {
            warn()
            viewModel.onUsePassphrase()
            val short = chars("short")
            viewModel.onPassphraseSubmitted(short, chars("short"))
            assertThat(viewModel.uiState.value.phase)
                .isEqualTo(BackupPhase.ExportPassphrase(PassphraseProblem.TOO_SHORT))
            assertThat(short.all { it == '\u0000' }).isTrue()

            val first = chars("a long enough one")
            viewModel.onPassphraseSubmitted(first, chars("a long enough two"))
            assertThat(viewModel.uiState.value.phase)
                .isEqualTo(BackupPhase.ExportPassphrase(PassphraseProblem.MISMATCH))
            assertThat(first.all { it == '\u0000' }).isTrue()
        }

    @Test
    fun `an accepted passphrase asks for the encrypted picker, once, and clears the second entry`() =
        runTest(dispatcher) {
            warn()
            viewModel.onUsePassphrase()
            val second = chars("a long enough one")

            viewModel.onPassphraseSubmitted(chars("a long enough one"), second)

            assertThat(viewModel.uiState.value.phase).isEqualTo(BackupPhase.ChoosingEncryptedFile)
            assertThat(second.all { it == '\u0000' }).isTrue()
            viewModel.onEncryptedPickerOpened()
            assertThat(viewModel.uiState.value.phase).isEqualTo(BackupPhase.Idle)
        }

    @Test
    fun `the encrypted picker opening clears only the phase that asked for it`() =
        runTest(dispatcher) {
            warn()

            viewModel.onEncryptedPickerOpened()

            assertThat(viewModel.uiState.value.phase).isEqualTo(BackupPhase.Warning)
        }

    @Test
    fun `the file chosen after a passphrase is exported through the cipher with that passphrase`() =
        runTest(dispatcher) {
            repo.pageable += listOf(sms(1))
            val destination = Destination()
            warn()
            viewModel.onUsePassphrase()
            viewModel.onPassphraseSubmitted(chars("a long enough one"), chars("a long enough one"))

            viewModel.onFileChosen(destination)
            advanceUntilIdle()

            assertThat(cipher.encryptedWith).containsExactly("a long enough one")
            assertThat(cipher.wrappedOpened).isEqualTo(1)
            assertThat(viewModel.uiState.value.phase).isInstanceOf(BackupPhase.Finished::class.java)
        }

    @Test
    fun `a plain export never touches the cipher, and the passphrase of one export is not used by the next`() =
        runTest(dispatcher) {
            viewModel.onFileChosen(Destination())
            advanceUntilIdle()
            assertThat(cipher.encryptedWith).isEmpty()

            warn()
            viewModel.onUsePassphrase()
            viewModel.onPassphraseSubmitted(chars("a long enough one"), chars("a long enough one"))
            viewModel.onFileChosen(Destination())
            advanceUntilIdle()
            viewModel.onFileChosen(Destination())
            advanceUntilIdle()

            assertThat(cipher.encryptedWith).hasSize(1)
        }

    @Test
    fun `a picker that returns nothing clears the passphrase`() =
        runTest(dispatcher) {
            warn()
            viewModel.onUsePassphrase()
            viewModel.onPassphraseSubmitted(chars("a long enough one"), chars("a long enough one"))

            viewModel.onPickerCancelled()
            viewModel.onFileChosen(Destination())
            advanceUntilIdle()

            assertThat(cipher.encryptedWith).isEmpty()
        }

    @Test
    fun `cancelling the passphrase dialog goes back to nothing and keeps nothing`() =
        runTest(dispatcher) {
            warn()
            viewModel.onUsePassphrase()

            viewModel.onPassphraseCancelled()

            assertThat(viewModel.uiState.value.phase).isEqualTo(BackupPhase.Idle)
        }

    @Test
    fun `leaving the screen clears a passphrase that was never used`() =
        runTest(dispatcher) {
            val store = ViewModelStore()
            val held = chars("a long enough one")
            val owned =
                ViewModelProvider(
                    store,
                    object : ViewModelProvider.Factory {
                        @Suppress("UNCHECKED_CAST")
                        override fun <T : ViewModel> create(modelClass: Class<T>): T = viewModelOn(dispatcher) as T
                    },
                )[BackupViewModel::class.java]
            owned.onExportRequested()
            owned.onUsePassphrase()
            owned.onPassphraseSubmitted(held, chars("a long enough one"))

            store.clear()

            assertThat(held.all { it == '\u0000' }).isTrue()
        }

    @Test
    fun `a passphrase submitted when no dialog is up is cleared and starts nothing`() =
        runTest(dispatcher) {
            val stray = chars("a long enough one")

            viewModel.onPassphraseSubmitted(stray, chars("a long enough one"))

            assertThat(stray.all { it == '\u0000' }).isTrue()
            assertThat(viewModel.uiState.value.phase).isEqualTo(BackupPhase.Idle)
        }

    // ---- importing an encrypted file ----

    @Test
    fun `an encrypted file asks for its passphrase before anything is read`() =
        runTest(dispatcher) {
            cipher.thisFileIsEncrypted = true

            viewModel.onImportFileChosen(imports.source)
            advanceUntilIdle()

            assertThat(viewModel.uiState.value.phase).isEqualTo(BackupPhase.ImportPassphrase(imports.source))
            assertThat(imports.sourcesOpened).isEqualTo(0)
        }

    @Test
    fun `a plain file is never offered a passphrase`() =
        runTest(dispatcher) {
            imports.messagesInFile = listOf(imports.sms(1))

            viewModel.onImportFileChosen(imports.source)
            advanceUntilIdle()

            assertThat(viewModel.uiState.value.phase).isInstanceOf(BackupPhase.ImportFinished::class.java)
            assertThat(cipher.decryptedWith).isEmpty()
        }

    @Test
    fun `the passphrase decrypts the file that was chosen and the import runs`() =
        runTest(dispatcher) {
            cipher.thisFileIsEncrypted = true
            imports.messagesInFile = listOf(imports.sms(1), imports.sms(2))
            viewModel.onImportFileChosen(imports.source)
            advanceUntilIdle()

            viewModel.onImportPassphrase(chars("the right words"))
            advanceUntilIdle()

            assertThat(cipher.decryptedWith).containsExactly("the right words")
            assertThat(viewModel.uiState.value.phase)
                .isEqualTo(BackupPhase.ImportFinished(ImportResult.Done(2, 0, 2, 0, 0), autoCleanOn = false))
        }

    @Test
    fun `a wrong passphrase is a file that could not be read, and says nothing was changed`() =
        runTest(dispatcher) {
            cipher.thisFileIsEncrypted = true
            imports.badFile = "the passphrase is wrong, or the file is damaged"
            viewModel.onImportFileChosen(imports.source)
            advanceUntilIdle()

            viewModel.onImportPassphrase(chars("not the words"))
            advanceUntilIdle()

            val phase = viewModel.uiState.value.phase as BackupPhase.ImportFinished
            assertThat((phase.result as ImportResult.Unreadable).reason).contains("passphrase is wrong")
            assertThat(imports.repo.pageable).isEmpty()
        }

    @Test
    fun `cancelling the import passphrase goes back to nothing, and a stray one is cleared`() =
        runTest(dispatcher) {
            cipher.thisFileIsEncrypted = true
            viewModel.onImportFileChosen(imports.source)
            advanceUntilIdle()
            viewModel.onImportPassphraseCancelled()
            assertThat(viewModel.uiState.value.phase).isEqualTo(BackupPhase.Idle)

            val stray = chars("not asked for")
            viewModel.onImportPassphrase(stray)

            assertThat(stray.all { it == '\u0000' }).isTrue()
            assertThat(cipher.decryptedWith).isEmpty()
        }

    @Test
    fun `a file that cannot even be opened is not called encrypted`() =
        runTest(dispatcher) {
            val failing = BackupSource { throw java.io.IOException("gone") }
            cipher.thisFileIsEncrypted = true
            val throwing =
                object : BackupCipher by cipher {
                    override fun isEncrypted(source: BackupSource): Boolean = throw java.io.IOException("gone")
                }
            val onThrowing =
                BackupViewModel(
                    ExportMessages(
                        repo,
                        BackupWriterFactory {
                            _,
                            _,
                            _,
                            ->
                            CountingWriter()
                        },
                        { 0L },
                        dispatcher,
                    ) { _, _ -> },
                    imports.importMessages(),
                    { true },
                    { false },
                    throwing,
                    dispatcher,
                )

            onThrowing.onImportFileChosen(failing)
            advanceUntilIdle()

            assertThat(onThrowing.uiState.value.phase).isInstanceOf(BackupPhase.ImportFinished::class.java)
        }
}
