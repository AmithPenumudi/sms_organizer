package app.smsorganizer.core.designsystem.testing

import android.graphics.Bitmap
import android.view.View
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.ComposeTestRule
import com.github.takahirom.roborazzi.captureRoboImage

/**
 * Captures [node] to [path] for Roborazzi to compare **once something has actually been drawn** (docs/07 §3.12).
 *
 * **Why this exists.** CI once failed `scheduled_empty` with a capture that was a single flat colour, (250, 250, 250),
 * across all 150,400 pixels: the window's background, with none of the screen drawn into it. The baseline has 225
 * colours. That is not a rendering difference a tolerance could be sized for. A comparison threshold loose enough to
 * accept it would accept a screen that really draws nothing, so the comparison is left exactly as strict as it was.
 *
 * **What the failure is, measured (docs/08 §7).** Reproduced about one run in twelve on a full `feature:inbox` run with
 * the CPUs busy, never on the class alone (0 in 20). In a failing run the semantics tree is **complete** (the screen's
 * nodes, their text and their bounds), and the window is attached, focused, visible and hardware accelerated, with no
 * layout pending: the content was composed and laid out and **a frame was never drawn into the window**. Waiting does not
 * recover it, which is why the 50 × 100 ms of sleeping this helper used to rely on bought nothing: no further draw is
 * ever scheduled, so the next capture reads the same window. **Asking the view to redraw does** (`invalidate()`), and
 * that is what each flat attempt now does before it looks again.
 *
 * It waits for the compose idle, takes a throwaway capture, and only when that has more than one colour hands the node
 * to Roborazzi. If nothing is drawn after [attempts] tries, each preceded by a redraw request, it **fails with a message
 * saying so**, which is also what a screen that really draws nothing deserves. No screenshot in this app is a single
 * flat colour.
 */
fun ComposeTestRule.captureWhenDrawn(
    node: SemanticsNodeInteraction,
    path: String,
    attempts: Int = DEFAULT_ATTEMPTS,
    pauseMillis: Long = DEFAULT_PAUSE_MILLIS,
) {
    val drawnAt =
        firstDrawnAttempt(
            attempts = attempts,
            pauseMillis = pauseMillis,
            capture = {
                waitForIdle()
                node.captureToImage().asAndroidBitmap()
            },
            requestRedraw = { composeView(node)?.redraw() },
        )
    if (drawnAt == null) {
        error(
            "nothing was drawn into $path: the capture was a single flat colour on each of $attempts attempts, " +
                "every one followed by a redraw request. Waiting longer is not the fix (docs/08 section 7)",
        )
    }
    // A capture that needed a redraw is worth seeing in a log: it is the race this exists for, happening.
    if (drawnAt > 0) System.err.println("captureWhenDrawn: $path needed a redraw request (drawn at attempt $drawnAt)")
    node.captureRoboImage(path)
}

/**
 * The retry loop, with the platform taken out so a test can drive it: the attempt (from 0) at which [capture] first
 * returned more than one colour, or null if none of [attempts] did. After every flat capture [requestRedraw] is called
 * and then [sleep], so a frame that was never drawn is asked for rather than waited for.
 */
internal fun firstDrawnAttempt(
    attempts: Int,
    pauseMillis: Long,
    capture: () -> Bitmap,
    requestRedraw: () -> Unit,
    sleep: (Long) -> Unit = Thread::sleep,
): Int? {
    repeat(attempts) { attempt ->
        if (!capture().isOneColour()) return attempt
        requestRedraw()
        sleep(pauseMillis)
    }
    return null
}

/** The Android view that hosts [node]'s composition, or null if the node is not in one. */
@OptIn(InternalComposeUiApi::class)
internal fun composeView(node: SemanticsNodeInteraction): View? =
    (node.fetchSemanticsNode().root as? ViewRootForTest)?.view

/** Asks for a new frame from the view and from the window's root, because either may be the one that never drew. */
internal fun View.redraw() {
    invalidate()
    rootView.invalidate()
}

/** True when every pixel equals the first: a frame that was never drawn, or a screen with nothing on it. */
internal fun Bitmap.isOneColour(): Boolean {
    val pixels = IntArray(width * height)
    getPixels(pixels, 0, width, 0, 0, width, height)
    val first = pixels.firstOrNull() ?: return true
    return pixels.all { it == first }
}

private const val DEFAULT_ATTEMPTS = 50
private const val DEFAULT_PAUSE_MILLIS = 100L
