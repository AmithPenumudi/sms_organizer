package app.smsorganizer.feature.settings

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import app.cash.turbine.test
import app.smsorganizer.core.designsystem.SmsOrganizerTheme
import app.smsorganizer.core.domain.AutoClean
import app.smsorganizer.core.model.AutoCleanSettings
import app.smsorganizer.core.testing.FakeSettingsRepository
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * FR-S8's screen and the one guard that is not a predicate (ADR-0021): a change that
 * could delete messages the user has not been shown the count of is **not stored until
 * the count is confirmed**; one that can only delete less is stored at once.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class SettingsAutoCleanTest {
    @get:Rule
    val compose = createComposeRule()

    private val settings = FakeSettingsRepository()
    private val asked = mutableListOf<AutoCleanSettings>()
    private var preview: suspend (
        AutoCleanSettings,
    ) -> AutoClean.Count = { AutoClean.Count(otps = 12, promotions = 30) }
    private var contactsGranted = true

    /** What was stored at the moment each run-now was asked for. */
    private val cleanedWith = mutableListOf<AutoCleanSettings>()
    private val viewModel by lazy {
        SettingsViewModel(
            settings,
            previewAutoClean = { requested ->
                asked += requested
                preview(requested)
            },
            notificationCapability = ::allowAllNotifications,
            contactsAccess = { contactsGranted },
            cleanNow = { cleanedWith += settings.autoCleanStored.value },
        )
    }

    @Before
    fun setMainDispatcher() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun resetMainDispatcher() = Dispatchers.resetMain()

    private val otpOn = AutoCleanSettings(otpEnabled = true, otpDays = 7)

    // ---- the view model ----

    @Test
    fun `auto-clean is off until chosen`() =
        runTest {
            viewModel.uiState.test {
                assertThat(awaitItem().autoClean.anyEnabled).isFalse()
                cancelAndIgnoreRemainingEvents()
            }
        }

    /** Nothing is stored, and nothing can delete, until the count has been seen. */
    @Test
    fun `turning a switch on shows the count and stores nothing yet`() =
        runTest {
            viewModel.uiState.test {
                awaitItem()
                viewModel.onChooseAutoClean(otpOn)

                val state = expectMostRecentItem()
                assertThat(state.confirming).isEqualTo(AutoCleanConfirmation(otpOn, AutoClean.Count(12, 30)))
                assertThat(state.autoClean.anyEnabled).isFalse()
                cancelAndIgnoreRemainingEvents()
            }
            assertThat(settings.autoCleanStored.value.anyEnabled).isFalse()
        }

    @Test
    fun `the count is asked for the settings that were chosen`() =
        runTest {
            viewModel.uiState.test {
                awaitItem()
                viewModel.onChooseAutoClean(AutoCleanSettings(promoEnabled = true, promoDays = 14))
                cancelAndIgnoreRemainingEvents()
            }

            assertThat(asked).containsExactly(AutoCleanSettings(promoEnabled = true, promoDays = 14))
        }

    @Test
    fun `confirming stores the change, and nothing is left to confirm`() =
        runTest {
            viewModel.uiState.test {
                awaitItem()
                viewModel.onChooseAutoClean(otpOn)
                viewModel.onConfirmAutoClean()

                val state = expectMostRecentItem()
                assertThat(state.confirming).isNull()
                assertThat(state.autoClean).isEqualTo(otpOn.copy(blockedCountSeen = true))
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `cancelling changes nothing`() =
        runTest {
            viewModel.uiState.test {
                awaitItem()
                viewModel.onChooseAutoClean(otpOn)
                viewModel.onCancelAutoClean()

                val state = expectMostRecentItem()
                assertThat(state.confirming).isNull()
                assertThat(state.autoClean.anyEnabled).isFalse()
                cancelAndIgnoreRemainingEvents()
            }
            assertThat(settings.autoCleanStored.value.anyEnabled).isFalse()
        }

    @Test
    fun `confirming with nothing asked stores nothing`() =
        runTest {
            viewModel.onConfirmAutoClean()

            assertThat(settings.autoCleanStored.value).isEqualTo(AutoCleanSettings())
        }

    /** The other half of the rule: less deletion needs no confirmation. */
    @Test
    fun `a larger N, or a switch going off, is stored at once with no count asked`() =
        runTest {
            settings.autoCleanStored.value =
                AutoCleanSettings(otpEnabled = true, otpDays = 7, promoEnabled = true, promoDays = 30)

            viewModel.uiState.test {
                awaitItem()
                viewModel.onChooseAutoClean(settings.autoCleanStored.value.copy(otpDays = 14))
                assertThat(expectMostRecentItem().autoClean.otpDays).isEqualTo(14)

                // The shorter one: switching off the longer shortens the age in Blocked, which is asked about.
                viewModel.onChooseAutoClean(settings.autoCleanStored.value.copy(otpEnabled = false))
                val state = expectMostRecentItem()
                assertThat(state.autoClean.otpEnabled).isFalse()
                assertThat(state.confirming).isNull()
                cancelAndIgnoreRemainingEvents()
            }
            assertThat(asked).isEmpty()
        }

    /** Nothing runs without contacts, and no count can be made: switching off must still work (2.16). */
    @Test
    fun `without contacts access the longer switch can still be turned off`() =
        runTest {
            contactsGranted = false
            preview = { throw SecurityException("contacts access is not granted") }
            val both = AutoCleanSettings(otpEnabled = true, otpDays = 7, promoEnabled = true, promoDays = 30)
            settings.autoCleanStored.value = both

            viewModel.uiState.test {
                awaitItem()
                viewModel.onChooseAutoClean(both.copy(promoEnabled = false))

                assertThat(expectMostRecentItem().autoClean.promoEnabled).isFalse()
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `a smaller N on a switch that is on needs the count`() =
        runTest {
            settings.autoCleanStored.value = otpOn

            viewModel.uiState.test {
                awaitItem()
                viewModel.onChooseAutoClean(otpOn.copy(otpDays = 3))

                assertThat(expectMostRecentItem().confirming?.settings?.otpDays).isEqualTo(3)
                cancelAndIgnoreRemainingEvents()
            }
            assertThat(settings.autoCleanStored.value.otpDays).isEqualTo(7)
        }

    /** The promotions half of the same rule: its switch going on, and its N going down. */
    @Test
    fun `promotions follow the same rule as codes`() =
        runTest {
            val promosOn = AutoCleanSettings(promoEnabled = true, promoDays = 30)

            viewModel.uiState.test {
                awaitItem()
                // Going on: confirmed first.
                viewModel.onChooseAutoClean(promosOn)
                assertThat(expectMostRecentItem().confirming?.settings?.promoEnabled).isTrue()
                assertThat(settings.autoCleanStored.value.promoEnabled).isFalse()
                viewModel.onConfirmAutoClean()
                assertThat(expectMostRecentItem().autoClean.promoEnabled).isTrue()

                // N down: confirmed first. N up: at once.
                viewModel.onChooseAutoClean(promosOn.copy(promoDays = 14))
                assertThat(expectMostRecentItem().confirming?.settings?.promoDays).isEqualTo(14)
                assertThat(settings.autoCleanStored.value.promoDays).isEqualTo(30)
                viewModel.onCancelAutoClean()
                viewModel.onChooseAutoClean(promosOn.copy(promoDays = 60))
                assertThat(expectMostRecentItem().autoClean.promoDays).isEqualTo(60)
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `a smaller N on a switch that is off changes what is stored with no count, because nothing will run`() =
        runTest {
            settings.autoCleanStored.value = AutoCleanSettings(otpEnabled = false, otpDays = 7)

            viewModel.uiState.test {
                awaitItem()
                viewModel.onChooseAutoClean(AutoCleanSettings(otpEnabled = false, otpDays = 3))

                assertThat(expectMostRecentItem().autoClean.otpDays).isEqualTo(3)
                cancelAndIgnoreRemainingEvents()
            }
            assertThat(asked).isEmpty()
        }

    @Test
    fun `turning the other switch on asks about the whole, and leaves the first as it was`() =
        runTest {
            settings.autoCleanStored.value = otpOn

            viewModel.uiState.test {
                awaitItem()
                viewModel.onChooseAutoClean(otpOn.copy(promoEnabled = true))
                viewModel.onConfirmAutoClean()

                val state = expectMostRecentItem()
                assertThat(state.autoClean.otpEnabled).isTrue()
                assertThat(state.autoClean.otpDays).isEqualTo(7)
                assertThat(state.autoClean.promoEnabled).isTrue()
                cancelAndIgnoreRemainingEvents()
            }
        }

    /** A cleaner switched on without its number having been seen is the one thing this is not. */
    @Test
    fun `a count that cannot be worked out changes nothing and says so`() =
        runTest {
            preview = { error("the provider is not readable") }

            viewModel.uiState.test {
                awaitItem()
                viewModel.onChooseAutoClean(otpOn)

                val state = expectMostRecentItem()
                assertThat(state.autoCleanCheckFailed).isTrue()
                assertThat(state.confirming).isNull()
                cancelAndIgnoreRemainingEvents()
            }
            assertThat(settings.autoCleanStored.value.anyEnabled).isFalse()
        }

    @Test
    fun `a later change that works clears the failure`() =
        runTest {
            preview = { error("the provider is not readable") }

            viewModel.uiState.test {
                awaitItem()
                viewModel.onChooseAutoClean(otpOn)
                preview = { AutoClean.Count(1, 0) }
                viewModel.onChooseAutoClean(otpOn)

                assertThat(expectMostRecentItem().autoCleanCheckFailed).isFalse()
                cancelAndIgnoreRemainingEvents()
            }
        }

    // ---- the screen ----

    /** TC-CLEAN-05: "Delete N messages now?" runs now, and with the settings just confirmed. */
    @Test
    fun `confirming asks for a run now, after the settings are stored`() =
        runTest {
            viewModel.uiState.test {
                awaitItem()
                viewModel.onChooseAutoClean(otpOn)
                assertThat(cleanedWith).isEmpty()

                viewModel.onConfirmAutoClean()

                assertThat(cleanedWith).containsExactly(otpOn.copy(blockedCountSeen = true))
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `cancelling asks for no run`() =
        runTest {
            viewModel.uiState.test {
                awaitItem()
                viewModel.onChooseAutoClean(otpOn)
                viewModel.onCancelAutoClean()

                assertThat(cleanedWith).isEmpty()
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `a switch already on offers the Blocked count, and confirming it records that it was seen`() =
        runTest {
            settings.autoCleanStored.value = otpOn

            viewModel.uiState.test {
                awaitItem()
                viewModel.onReviewBlockedClean()
                assertThat(expectMostRecentItem().confirming?.settings).isEqualTo(otpOn)

                viewModel.onConfirmAutoClean()

                assertThat(expectMostRecentItem().autoClean).isEqualTo(otpOn.copy(blockedCountSeen = true))
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `the offer is there while a switch is on and the count unseen`() {
        val events = mutableListOf<SettingsEvent>()
        show(SettingsUiState(autoClean = otpOn), events)

        compose.onNodeWithTag(SettingsTestTags.CLEAN_REVIEW_BLOCKED).performScrollTo().performClick()

        assertThat(events).containsExactly(SettingsEvent.ReviewBlockedClean)
    }

    @Test
    fun `there is no offer once the count has been seen`() {
        show(SettingsUiState(autoClean = otpOn.copy(blockedCountSeen = true)))

        compose.onNodeWithTag(SettingsTestTags.CLEAN_REVIEW_BLOCKED).assertDoesNotExist()
    }

    /** Step 2.16: unavailable and saying why, not a switch that silently does nothing. */
    @Test
    fun `without contacts access a switch cannot be turned on, and the screen says why`() {
        val events = mutableListOf<SettingsEvent>()
        show(SettingsUiState(canReadContacts = false), events)

        compose.onNodeWithTag(SettingsTestTags.CLEAN_OTP).performScrollTo().assertIsNotEnabled()
        compose.onNodeWithTag(SettingsTestTags.CLEAN_PROMO).performScrollTo().assertIsNotEnabled()
        compose.onNodeWithTag(SettingsTestTags.CLEAN_NEEDS_CONTACTS).performScrollTo().assertIsDisplayed()
        assertThat(events).isEmpty()
    }

    /** Turning off can only delete less, so it stays possible; there is nothing else to choose. */
    @Test
    fun `without contacts access a switch that is on can still be turned off`() {
        val events = mutableListOf<SettingsEvent>()
        show(SettingsUiState(autoClean = otpOn, canReadContacts = false), events)

        compose.onNodeWithTag(SettingsTestTags.cleanOtpDays(7)).assertDoesNotExist()
        compose.onNodeWithTag(SettingsTestTags.CLEAN_OTP).performScrollTo().performClick()

        assertThat(events).containsExactly(SettingsEvent.ChooseAutoClean(otpOn.copy(otpEnabled = false)))
    }

    @Test
    fun `contacts access is asked again when the screen comes back`() =
        runTest {
            contactsGranted = false
            viewModel.uiState.test {
                assertThat(expectMostRecentItem().canReadContacts).isFalse()

                contactsGranted = true
                viewModel.onRefreshContactsAccess()

                assertThat(expectMostRecentItem().canReadContacts).isTrue()
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `the switches show what is stored, and a day choice appears only for a switch that is on`() {
        show(SettingsUiState(autoClean = otpOn))

        compose.onNodeWithTag(SettingsTestTags.CLEAN_OTP).performScrollTo().assertIsOn()
        compose.onNodeWithTag(SettingsTestTags.cleanOtpDays(7)).performScrollTo().assertIsDisplayed()
        compose.onNodeWithTag(SettingsTestTags.cleanPromoDays(30)).assertDoesNotExist()
    }

    @Test
    fun `tapping the OTP switch asks for the opposite, leaving the rest`() {
        val events = mutableListOf<SettingsEvent>()
        show(SettingsUiState(autoClean = AutoCleanSettings(promoEnabled = true)), events)

        compose.onNodeWithTag(SettingsTestTags.CLEAN_OTP).performScrollTo().performClick()

        assertThat(
            events,
        ).containsExactly(SettingsEvent.ChooseAutoClean(AutoCleanSettings(otpEnabled = true, promoEnabled = true)))
    }

    @Test
    fun `a switch that is off offers no day choices, and each one that is on offers its own`() {
        show(SettingsUiState(autoClean = AutoCleanSettings(promoEnabled = true)))

        compose.onNodeWithTag(SettingsTestTags.cleanOtpDays(7)).assertDoesNotExist()
        compose.onNodeWithTag(SettingsTestTags.cleanPromoDays(30)).performScrollTo().assertIsDisplayed()
    }

    @Test
    fun `tapping a switch asks for the opposite, leaving the rest`() {
        val events = mutableListOf<SettingsEvent>()
        show(SettingsUiState(autoClean = otpOn), events)

        compose.onNodeWithTag(SettingsTestTags.CLEAN_PROMO).performScrollTo().performClick()

        assertThat(events).containsExactly(SettingsEvent.ChooseAutoClean(otpOn.copy(promoEnabled = true)))
    }

    @Test
    fun `choosing a number of days asks for it on that switch only`() {
        val events = mutableListOf<SettingsEvent>()
        show(SettingsUiState(autoClean = otpOn.copy(promoEnabled = true)), events)

        compose.onNodeWithTag(SettingsTestTags.cleanOtpDays(3)).performScrollTo().performClick()
        compose.onNodeWithTag(SettingsTestTags.cleanPromoDays(90)).performScrollTo().performClick()

        assertThat(events)
            .containsExactly(
                SettingsEvent.ChooseAutoClean(otpOn.copy(promoEnabled = true, otpDays = 3)),
                SettingsEvent.ChooseAutoClean(otpOn.copy(promoEnabled = true, promoDays = 90)),
            ).inOrder()
    }

    @Test
    fun `the confirmation says how many, and its buttons confirm or cancel`() {
        val events = mutableListOf<SettingsEvent>()
        show(
            SettingsUiState(confirming = AutoCleanConfirmation(otpOn, AutoClean.Count(otps = 40, promotions = 2))),
            events,
        )

        compose.onNodeWithTag(SettingsTestTags.CLEAN_CONFIRM).assertIsDisplayed()
        compose.onNodeWithText("Delete 42 messages now?").assertIsDisplayed()
        compose.onNodeWithTag(SettingsTestTags.CLEAN_CONFIRM_YES).performClick()
        compose.onNodeWithTag(SettingsTestTags.CLEAN_CONFIRM_NO).performClick()

        assertThat(events).containsExactly(SettingsEvent.ConfirmAutoClean, SettingsEvent.CancelAutoClean).inOrder()
    }

    @Test
    fun `the confirmation of one message is singular`() {
        show(SettingsUiState(confirming = AutoCleanConfirmation(otpOn, AutoClean.Count(otps = 1, promotions = 0))))

        compose.onNodeWithText("Delete 1 message now?").assertIsDisplayed()
    }

    @Test
    fun `no confirmation is drawn when nothing is being confirmed`() {
        show(SettingsUiState())

        compose.onNodeWithTag(SettingsTestTags.CLEAN_CONFIRM).assertDoesNotExist()
    }

    @Test
    fun `a count that could not be worked out is said`() {
        show(SettingsUiState(autoCleanCheckFailed = true))

        compose.onNodeWithTag(SettingsTestTags.CLEAN_CHECK_FAILED).performScrollTo().assertIsDisplayed()
    }

    private fun show(
        state: SettingsUiState,
        events: MutableList<SettingsEvent> = mutableListOf(),
    ) = compose.setContent {
        SmsOrganizerTheme { SettingsScreen(state = state, onEvent = { events += it }) }
    }
}
