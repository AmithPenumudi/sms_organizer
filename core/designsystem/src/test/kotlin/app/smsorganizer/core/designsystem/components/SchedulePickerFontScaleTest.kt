package app.smsorganizer.core.designsystem.components

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import app.smsorganizer.core.designsystem.ComposerTestTags
import app.smsorganizer.core.designsystem.SmsOrganizerTheme
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * **TC-UI-19 and TC-UI-20** (step 2.39): the schedule picker at a large font.
 *
 * Both were reported on the owner's own phone at the largest font setting: the dial's a.m./p.m.
 * toggle was clipped, and "Allow exact times" sat below the bottom of the dialog, reachable only
 * by scrolling. They are one dialog and one cause — the dial does not fit — but they are two
 * failures, and the mutant table in `docs/07` §3.12 shows each test failing for its own reason.
 *
 * **What a semantics test can and cannot see.** Compose's semantics tree knows nothing about
 * clipping: a label cropped to half its width reports the same text as one drawn whole. So
 * TC-UI-19's *clipping* is pinned by a screenshot baseline, and what is asserted here is the
 * mechanism that prevents it — keyboard entry above "Larger", the dial below it. TC-UI-20 is
 * different: "is it on screen without scrolling" is exactly what `assertIsDisplayed` answers,
 * so that one is asserted directly.
 */
@RunWith(RobolectricTestRunner::class)
// A real phone's size. Robolectric's default 320x470 is far shorter than the Pixel this
// was reported on, and at font scale 2 almost nothing fits in it -- which would have made
// these tests fail for the screen rather than for the defect.
@Config(qualifiers = "w360dp-h720dp")
class SchedulePickerFontScaleTest {
    @get:Rule
    val compose = createComposeRule()

    private val utc = ZoneId.of("UTC")
    private val now = ZonedDateTime.of(2026, 12, 14, 9, 0, 0, 0, utc).toInstant().toEpochMilli()
    private val oneHourOn = now + 3_600_000L

    /**
     * **TC-UI-20**, and the one that is a direct assertion: at the largest font the button must
     * be on screen when the dialog opens. Note there is no `performScrollTo` here — the existing
     * `SchedulePickerDialogTest` has one, which is how this defect sat in a passing test suite.
     */
    @Test
    fun `allow exact times is on screen without scrolling -- TC-UI-20`() {
        show(fontScale = 2f, exactAllowed = false)

        assertWhollyOnScreen(ComposerTestTags.PICKER_EXACT_SETTINGS)
    }

    @Test
    fun `the notice itself is on screen without scrolling -- TC-UI-20`() {
        show(fontScale = 2f, exactAllowed = false)

        assertWhollyOnScreen(ComposerTestTags.PICKER_EXACT_NOTICE)
    }

    @Test
    fun `it is still on screen at the step below the largest -- TC-UI-20`() {
        show(fontScale = 1.3f, exactAllowed = false)

        assertWhollyOnScreen(ComposerTestTags.PICKER_EXACT_SETTINGS)
    }

    /**
     * **TC-UI-19**: above "Larger" the time is typed, not dialled. `TimeInput` puts the hour and
     * minute in text fields, so the fields are what tells the two apart — and its a.m./p.m.
     * control grows with the text instead of cropping it.
     */
    @Test
    fun `a large font gets keyboard entry, whose am pm does not crop -- TC-UI-19`() {
        show(fontScale = 2f)

        compose.onAllNodes(hasSetTextAction()).assertCountEquals(2)
    }

    @Test
    fun `the default font still gets the dial -- TC-UI-19`() {
        show(fontScale = 1f)

        // The dial has no text fields: a mutation that switched everyone to keyboard entry
        // would pass the test above and fail this one.
        compose.onAllNodes(hasSetTextAction()).assertCountEquals(0)
    }

    @Test
    fun `the switch happens at Larger, not only at the largest -- TC-UI-19`() {
        show(fontScale = 1.3f)

        compose.onAllNodes(hasSetTextAction()).assertCountEquals(2)
    }

    @Test
    fun `Large keeps the dial, because it still fits -- TC-UI-19`() {
        show(fontScale = 1.15f)

        compose.onAllNodes(hasSetTextAction()).assertCountEquals(0)
    }

    /**
     * **`assertIsDisplayed` is not enough here, and a baseline is what proved it.** It passes for
     * a node that is in the hierarchy and partly within the window, so the first version of this
     * test went green while the button was still cut off the bottom of the dialog -- the very
     * thing TC-UI-20 is about. This asserts the whole of it is inside the window.
     */
    private fun assertWhollyOnScreen(tag: String) {
        val bounds = compose.onNodeWithTag(tag).assertIsDisplayed().getUnclippedBoundsInRoot()
        // The dialog's own window, not `onRoot()`: a dialog puts a second root in the tree and
        // `onRoot()` then matches two nodes and throws, which looked like a failing assertion
        // the first time and was a broken one.
        val dialog = compose.onNode(isDialog()).getUnclippedBoundsInRoot()
        assertThat(bounds.bottom.value).isAtMost(dialog.bottom.value)
        assertThat(bounds.top.value).isAtLeast(dialog.top.value)
    }

    private fun show(
        fontScale: Float,
        exactAllowed: Boolean = true,
    ) {
        // Set on the runtime, not with a `CompositionLocalProvider`: the picker lives in an
        // `AlertDialog`, which is its own window and re-provides `LocalDensity` from the real
        // display -- an override wrapped around `setContent` never reaches inside it. That cost
        // an hour the first time, so it is written down here.
        RuntimeEnvironment.setFontScale(fontScale)
        compose.setContent {
            run {
                SmsOrganizerTheme(dynamicColor = false) {
                    SchedulePickerDialog(
                        initialAt = oneHourOn,
                        now = now,
                        exactAllowed = exactAllowed,
                        onOpenExactSettings = {},
                        onConfirm = {},
                        onDismiss = {},
                        zone = utc,
                    )
                }
            }
        }
        // The picker opens on the day; the time is the second page.
        compose.onNodeWithTag(ComposerTestTags.PICKER_DATE_NEXT).performClick()
        compose.waitForIdle()
    }
}
