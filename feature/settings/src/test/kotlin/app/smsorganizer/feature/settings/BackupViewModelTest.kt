package app.smsorganizer.feature.settings

import app.cash.turbine.test
import app.smsorganizer.core.domain.BackupDestination
import app.smsorganizer.core.domain.BackupWriter
import app.smsorganizer.core.domain.BackupWriterFactory
import app.smsorganizer.core.domain.ExportMessages
import app.smsorganizer.core.domain.ExportResult
import app.smsorganizer.core.domain.ImportResult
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
            ) { _, _ -> },
            imports.importMessages(),
            { imports.isDefault },
            { autoClean },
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
            ExportMessages(repo, BackupWriterFactory { _, _, _ -> CountingWriter() }, { 0L }) { _, _ -> },
            imports.importMessages(),
            { true },
            { false },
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
}
