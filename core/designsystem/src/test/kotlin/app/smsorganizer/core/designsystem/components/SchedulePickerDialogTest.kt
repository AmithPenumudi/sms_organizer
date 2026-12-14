package app.smsorganizer.core.designsystem.components

import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import app.smsorganizer.core.designsystem.ComposerTestTags
import app.smsorganizer.core.designsystem.SmsOrganizerTheme
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * The picker (FR-M21, TC-SCHED-04's first half): the time it hands back is the time it showed, a moment that has
 * passed cannot be confirmed, and the exact-alarm notice is there before the user commits and only then.
 */
@RunWith(RobolectricTestRunner::class)
class SchedulePickerDialogTest {
    @get:Rule
    val compose = createComposeRule()

    private val utc = ZoneId.of("UTC")
    private val now = ZonedDateTime.of(2026, 12, 14, 9, 0, 0, 0, utc).toInstant().toEpochMilli()
    private val oneHourOn = now + 3_600_000L
    private val earlierToday = now - 3_600_000L

    private val confirmed = mutableListOf<Long>()
    private var dismissed = 0
    private var openedSettings = 0

    private fun show(
        initialAt: Long,
        exactAllowed: Boolean = true,
    ) {
        compose.setContent {
            SmsOrganizerTheme(dynamicColor = false) {
                SchedulePickerDialog(
                    initialAt = initialAt,
                    now = now,
                    exactAllowed = exactAllowed,
                    onOpenExactSettings = { openedSettings++ },
                    onConfirm = { confirmed += it },
                    onDismiss = { dismissed++ },
                    zone = utc,
                )
            }
        }
    }

    private fun next() = compose.onNodeWithTag(ComposerTestTags.PICKER_DATE_NEXT).performClick()

    @Test
    fun `a future time confirms as exactly the time it started at`() {
        show(oneHourOn)

        next()
        compose.onNodeWithTag(ComposerTestTags.PICKER_PAST).assertDoesNotExist()
        compose.onNodeWithTag(ComposerTestTags.PICKER_CONFIRM).assertIsEnabled().performClick()

        assertThat(confirmed).containsExactly(oneHourOn)
    }

    @Test
    fun `a time earlier today is refused where the user can see why`() {
        show(earlierToday)

        next()

        compose.onNodeWithTag(ComposerTestTags.PICKER_PAST).assertExists()
        compose.onNodeWithTag(ComposerTestTags.PICKER_CONFIRM).assertIsNotEnabled().performClick()
        assertThat(confirmed).isEmpty()
    }

    @Test
    fun `a time of exactly now has already passed`() {
        show(now)
        next()
        compose.onNodeWithTag(ComposerTestTags.PICKER_CONFIRM).assertIsNotEnabled()
    }

    @Test
    fun `tomorrow at the same clock time is allowed even though the clock reads earlier`() {
        show(earlierToday + 86_400_000L)

        next()

        compose.onNodeWithTag(ComposerTestTags.PICKER_PAST).assertDoesNotExist()
        compose.onNodeWithTag(ComposerTestTags.PICKER_CONFIRM).assertIsEnabled().performClick()
        assertThat(confirmed).containsExactly(earlierToday + 86_400_000L)
    }

    private fun pickDay(label: String) {
        compose.onNode(hasText("December $label, 2026", substring = true)).performClick()
    }

    @Test
    fun `a day that has gone cannot be chosen, the choice stays where it was`() {
        show(oneHourOn + 86_400_000L)

        pickDay("13")
        next()
        compose.onNodeWithTag(ComposerTestTags.PICKER_CONFIRM).assertIsEnabled().performClick()

        assertThat(confirmed).containsExactly(oneHourOn + 86_400_000L)
    }

    @Test
    fun `today can be chosen`() {
        show(oneHourOn + 86_400_000L)

        pickDay("14")
        next()
        compose.onNodeWithTag(ComposerTestTags.PICKER_CONFIRM).assertIsEnabled().performClick()

        assertThat(confirmed).containsExactly(oneHourOn)
    }

    @Test
    fun `a later day can be chosen and keeps the clock time`() {
        show(oneHourOn)

        pickDay("17")
        next()
        compose.onNodeWithTag(ComposerTestTags.PICKER_CONFIRM).performClick()

        assertThat(confirmed).containsExactly(oneHourOn + 3 * 86_400_000L)
    }

    @Test
    fun `the exact-alarm notice is shown only when exact alarms are not allowed`() {
        show(oneHourOn, exactAllowed = false)
        next()
        compose.onNodeWithTag(ComposerTestTags.PICKER_EXACT_NOTICE).assertExists()
    }

    @Test
    fun `no notice when exact alarms are allowed`() {
        show(oneHourOn, exactAllowed = true)
        next()
        compose.onNodeWithTag(ComposerTestTags.PICKER_EXACT_NOTICE).assertDoesNotExist()
    }

    @Test
    fun `the notice's button takes the user to the system page and does not schedule anything`() {
        show(oneHourOn, exactAllowed = false)
        next()

        compose.onNodeWithTag(ComposerTestTags.PICKER_EXACT_SETTINGS).performScrollTo().performClick()

        assertThat(openedSettings).isEqualTo(1)
        assertThat(confirmed).isEmpty()
    }
}
