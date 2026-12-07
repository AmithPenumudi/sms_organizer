package app.smsorganizer.feature.search

import app.cash.turbine.test
import app.smsorganizer.core.domain.Search
import app.smsorganizer.core.model.Contact
import app.smsorganizer.core.model.Message
import app.smsorganizer.core.model.MessageBox
import app.smsorganizer.core.testing.FakeContactRepository
import app.smsorganizer.core.testing.FakeMessageRepository
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test

/**
 * TC-SRCH-01 (docs/07 §3.11), the half above the screen: what is typed, when
 * the provider is asked, and what the screen is told while the answer is on its
 * way.
 *
 * The real [Search] over fake repositories, not a fake use case: the naming of
 * a result and the refusal to search for nothing are rules worth keeping in the
 * picture, and a fake use case would answer whatever it was handed.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SearchViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val messages = FakeMessageRepository()

    @Before
    fun useTheTestDispatcher() {
        Dispatchers.setMain(dispatcher)
    }

    @After
    fun releaseTheMainDispatcher() {
        Dispatchers.resetMain()
    }

    @Test
    fun `what is typed is on screen at once`() =
        runTest(dispatcher) {
            val viewModel = viewModel()

            viewModel.uiState.test {
                assertThat(awaitItem().query).isEmpty()

                viewModel.onQueryChange("keys")
                runCurrent()

                // Before the debounce has elapsed and before any search has
                // run: a field that waits a quarter of a second to show a
                // letter is a field nobody can type in.
                assertThat(awaitItem().query).isEqualTo("keys")
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `a word typed one letter at a time is one search, not four`() =
        runTest(dispatcher) {
            val viewModel = viewModel()

            viewModel.uiState.test {
                awaitItem()
                "keys".forEachIndexed { index, _ ->
                    viewModel.onQueryChange("keys".take(index + 1))
                    advanceTimeBy(DEBOUNCE_MS / 2)
                }
                advanceTimeBy(DEBOUNCE_MS * 2)

                // A `LIKE` over every message the phone holds (docs/04 §7), so
                // the three answers nobody would ever have seen are three scans
                // of the whole store.
                assertThat(messages.searchQueries).containsExactly("keys")
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `nothing is said about nothing being found until the search has run`() =
        runTest(dispatcher) {
            messages.searchResults += message(body = "the keys are in the drawer")
            val viewModel = viewModel()

            viewModel.uiState.test {
                awaitItem()
                viewModel.onQueryChange("keys")
                runCurrent()

                // Typed, not yet searched. `isEmpty` here would put "No
                // messages found" under every word as it is typed and take it
                // away again a moment later.
                val typing = expectMostRecentItem()
                assertThat(typing.isEmpty).isFalse()
                assertThat(typing.isPrompting).isFalse()

                advanceTimeBy(DEBOUNCE_MS * 2)

                assertThat(expectMostRecentItem().results).hasSize(1)
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `a search that finds nothing says so`() =
        runTest(dispatcher) {
            val viewModel = viewModel()

            viewModel.uiState.test {
                awaitItem()
                viewModel.onQueryChange("insurance")
                advanceTimeBy(DEBOUNCE_MS * 2)

                assertThat(expectMostRecentItem().isEmpty).isTrue()
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `an empty field is a prompt, not an answer`() =
        runTest(dispatcher) {
            val viewModel = viewModel()

            viewModel.uiState.test {
                assertThat(awaitItem().isPrompting).isTrue()

                viewModel.onQueryChange("keys")
                advanceTimeBy(DEBOUNCE_MS * 2)
                viewModel.onQueryChange("")
                advanceTimeBy(DEBOUNCE_MS * 2)

                // Cleared, so back to the prompt -- and the provider was never
                // asked for everything (`Search` refuses a blank query).
                assertThat(expectMostRecentItem().isPrompting).isTrue()
                assertThat(messages.searchQueries).containsExactly("keys")
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `a field holding nothing but spaces is a prompt too`() =
        runTest(dispatcher) {
            val viewModel = viewModel()

            viewModel.uiState.test {
                awaitItem()
                viewModel.onQueryChange("   ")
                advanceTimeBy(DEBOUNCE_MS * 2)

                // A space is what a phone keyboard offers after a word, so it
                // is one tap away from empty. "No messages found" there would
                // be a claim about the phone made with no question asked.
                val state = expectMostRecentItem()
                assertThat(state.isPrompting).isTrue()
                assertThat(state.isEmpty).isFalse()
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `typing a letter and taking it away again is not a second search`() =
        runTest(dispatcher) {
            val viewModel = viewModel()

            viewModel.uiState.test {
                awaitItem()
                viewModel.onQueryChange("keys")
                advanceTimeBy(DEBOUNCE_MS * 2)
                viewModel.onQueryChange("keysx")
                // The collector has to resume on "keysx" before the letter goes
                // away again: what is typed is held in a `StateFlow`, and a
                // `StateFlow` set twice without a yield in between delivers only
                // the second value -- which would collapse this pair before the
                // code under test ever saw it.
                runCurrent()
                viewModel.onQueryChange("keys")
                advanceTimeBy(DEBOUNCE_MS * 2)

                // The pause only collapses what happens inside it. Two pauses
                // around the same word are two whole-store scans for an answer
                // that is already on screen.
                assertThat(messages.searchQueries).containsExactly("keys")
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `results carry the name the rest of the app uses`() =
        runTest(dispatcher) {
            messages.searchResults += message(body = "the keys are in the drawer")
            val viewModel = viewModel(saved = mapOf(SENDER to Contact("Sakura")))

            viewModel.uiState.test {
                awaitItem()
                viewModel.onQueryChange("keys")
                advanceTimeBy(DEBOUNCE_MS * 2)

                assertThat(expectMostRecentItem().results.single().displayName).isEqualTo("Sakura")
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `a query the screen opened with is searched for`() =
        runTest(dispatcher) {
            messages.searchResults += message(body = "the keys are in the drawer")
            val viewModel = viewModel(initialQuery = "keys")

            viewModel.uiState.test {
                // In the field before anything has been asked for, so a screen
                // opened with a query does not start blank and then fill in.
                assertThat(awaitItem().query).isEqualTo("keys")

                advanceTimeBy(DEBOUNCE_MS * 2)

                assertThat(expectMostRecentItem().results).hasSize(1)
                cancelAndIgnoreRemainingEvents()
            }
        }

    private fun viewModel(
        initialQuery: String = "",
        saved: Map<String, Contact> = emptyMap(),
    ) = SearchViewModel(
        search = Search(messages = messages, contacts = FakeContactRepository(saved)),
        initialQuery = initialQuery,
    )

    private fun message(body: String) =
        Message(
            id = 1,
            threadId = 7,
            address = SENDER,
            body = body,
            timestamp = 1_000L,
            box = MessageBox.INBOX,
            isRead = true,
        )

    private companion object {
        const val SENDER = "+919876500000"

        /** [SearchViewModel]'s own typing pause, which these tests step over. */
        const val DEBOUNCE_MS = 250L
    }
}
