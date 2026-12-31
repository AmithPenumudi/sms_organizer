package app.smsorganizer.feature.compose

import androidx.compose.runtime.Composable
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import app.smsorganizer.core.designsystem.ComposerTestTags
import app.smsorganizer.core.designsystem.SmsOrganizerTheme
import app.smsorganizer.core.designsystem.components.SchedulePickerDialog
import app.smsorganizer.core.designsystem.testing.captureWhenDrawn
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * **TC-UI-19** (step 2.39): the schedule picker at the largest font, as an image.
 *
 * These exist because **clipping is the one thing a semantics assertion cannot see** — a label
 * cropped to half its width reports the same text as one drawn whole, so
 * `SchedulePickerFontScaleTest` can pin the input *mode* and not the pixels. Only a baseline can
 * say the a.m./p.m. control is drawn intact.
 *
 * It is also the gap that let this defect live: **no committed baseline showed any dialog at a
 * font scale above 1.0**, so a suite of 80-odd images had nothing to say about the screen the
 * owner reported.
 *
 * The font scale is set on the Robolectric runtime rather than with a `CompositionLocalProvider`,
 * because the picker is an `AlertDialog` — its own window, which re-provides `LocalDensity` from
 * the display and ignores an override wrapped around `setContent`.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
// The viewport the defect reproduces in, measured in `SchedulePickerFontScaleTest`: at font
// scale 2 the pre-fix dialog hides "Allow exact times" at 560 dp of height and not at 640 dp.
// The largest font together with a larger display size is what gets a Pixel there.
@Config(qualifiers = "w360dp-h560dp")
class PickerFontScaleScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun timePageAtDoubleFontScale() = capture("picker_time_font_scale_2", exactAllowed = true)

    /** The same page with the notice that step 2.39 found below the fold (TC-UI-20). */
    @Test
    fun timePageWithTheExactNoticeAtDoubleFontScale() =
        capture("picker_exact_notice_font_scale_2", exactAllowed = false)

    private fun capture(
        name: String,
        exactAllowed: Boolean,
    ) {
        RuntimeEnvironment.setFontScale(2f)
        compose.setContent { Picker(exactAllowed) }
        compose.onNodeWithTag(ComposerTestTags.PICKER_DATE_NEXT).performClick()
        compose.waitForIdle()
        compose.captureWhenDrawn(compose.onNode(isDialog()), "src/test/screenshots/$name.png")
    }

    @Composable
    private fun Picker(exactAllowed: Boolean) {
        SmsOrganizerTheme(darkTheme = false, dynamicColor = false) {
            SchedulePickerDialog(
                initialAt = AT,
                now = NOW,
                exactAllowed = exactAllowed,
                onOpenExactSettings = {},
                onConfirm = {},
                onDismiss = {},
                zone = ZoneId.of("UTC"),
            )
        }
    }

    private companion object {
        val NOW: Long =
            ZonedDateTime.of(2026, 12, 14, 9, 0, 0, 0, ZoneId.of("UTC")).toInstant().toEpochMilli()
        val AT: Long = NOW + 3_600_000L
    }
}
