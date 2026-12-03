package app.smsorganizer.feature.onboarding

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test

/**
 * TC-ROLE-05 (docs/07 §3.5): read-only mode follows the role, both ways, for
 * FR-M13.
 *
 * TC-ROLE-02 and TC-ROLE-03 cover the same requirement against a real device,
 * where the role can actually be granted and revoked. This test covers the
 * decision the app makes from that answer, which is pure logic and therefore
 * belongs in a JVM test that runs on every push (docs/07 §1).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class OnboardingViewModelTest {
    private val dispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        // viewModelScope is hard-wired to Dispatchers.Main, so it is the one
        // dispatcher that has to be replaced rather than injected (docs/10 §3.5).
        Dispatchers.setMain(dispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `not the default SMS app means read-only with the role on offer`() =
        runTest(dispatcher) {
            val viewModel = OnboardingViewModel(FakeDefaultSmsAppRepository(isDefaultSmsApp = false))

            val state = viewModel.uiState.value
            assertThat(state.isDefaultSmsApp).isFalse()
            assertThat(state.isReadOnly).isTrue()
            assertThat(state.canRequestDefaultSmsApp).isTrue()
        }

    @Test
    fun `being the default SMS app means not read-only and nothing to request`() =
        runTest(dispatcher) {
            val viewModel = OnboardingViewModel(FakeDefaultSmsAppRepository(isDefaultSmsApp = true))

            val state = viewModel.uiState.value
            assertThat(state.isReadOnly).isFalse()
            assertThat(state.canRequestDefaultSmsApp).isFalse()
        }

    @Test
    fun `a device with no SMS role is read-only with nothing to request`() =
        runTest(dispatcher) {
            val viewModel =
                OnboardingViewModel(
                    FakeDefaultSmsAppRepository(isDefaultSmsApp = false, roleAvailable = false),
                )

            val state = viewModel.uiState.value
            assertThat(state.isReadOnly).isTrue()
            assertThat(state.canRequestDefaultSmsApp).isFalse()
        }

    @Test
    fun `losing the role turns read-only mode on without a resume`() =
        runTest(dispatcher) {
            val repository = FakeDefaultSmsAppRepository(isDefaultSmsApp = true)
            val viewModel = OnboardingViewModel(repository)
            testScheduler.advanceUntilIdle()

            repository.broadcastRoleChange(isDefaultSmsApp = false)
            testScheduler.advanceUntilIdle()

            assertThat(viewModel.uiState.value.isReadOnly).isTrue()
        }

    @Test
    fun `gaining the role turns read-only mode off without a resume`() =
        runTest(dispatcher) {
            val repository = FakeDefaultSmsAppRepository(isDefaultSmsApp = false)
            val viewModel = OnboardingViewModel(repository)
            testScheduler.advanceUntilIdle()

            repository.broadcastRoleChange(isDefaultSmsApp = true)
            testScheduler.advanceUntilIdle()

            assertThat(viewModel.uiState.value.isReadOnly).isFalse()
        }

    @Test
    fun `refresh notices a role change that arrived with no broadcast`() =
        runTest(dispatcher) {
            val repository = FakeDefaultSmsAppRepository(isDefaultSmsApp = false)
            val viewModel = OnboardingViewModel(repository)
            testScheduler.advanceUntilIdle()
            val readsBefore = repository.reads

            // The user granted the role in Settings while this screen was paused.
            repository.changeRoleWithoutBroadcast(isDefaultSmsApp = true)
            assertThat(viewModel.uiState.value.isReadOnly).isTrue()

            viewModel.refresh()

            assertThat(viewModel.uiState.value.isReadOnly).isFalse()
            assertThat(repository.reads).isGreaterThan(readsBefore)
        }
}
