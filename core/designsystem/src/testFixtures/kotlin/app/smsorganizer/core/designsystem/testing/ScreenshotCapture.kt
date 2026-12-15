package app.smsorganizer.core.designsystem.testing

import android.graphics.Bitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.printToString
import androidx.compose.ui.test.junit4.ComposeTestRule
import com.github.takahirom.roborazzi.captureRoboImage

/**
 * Captures [node] to [path] for Roborazzi to compare **once something has actually been drawn** (docs/07 §3.12).
 *
 * **Why this exists.** CI once failed `scheduled_empty` with a capture that was a single flat colour, (250, 250, 250),
 * across all 150,400 pixels: the window's background, with none of the screen drawn into it. The baseline has 225
 * colours. That is not a rendering difference a tolerance could be sized for: it is a frame captured before the first
 * draw, and the same bytes passed on another run. A comparison threshold loose enough to accept it would accept a screen
 * that really draws nothing, so the comparison is left exactly as strict as it was and the race is closed instead.
 *
 * It waits for the compose idle, takes a throwaway capture, and only when that has more than one colour hands the node
 * to Roborazzi. If nothing is drawn after [attempts] tries it **fails with a message saying so**, which is also what a
 * screen that really draws nothing deserves. No screenshot in this app is a single flat colour.
 */
fun ComposeTestRule.captureWhenDrawn(
    node: SemanticsNodeInteraction,
    path: String,
    attempts: Int = DEFAULT_ATTEMPTS,
    pauseMillis: Long = DEFAULT_PAUSE_MILLIS,
) {
    repeat(attempts) {
        waitForIdle()
        if (it > 0) System.err.println("DIAG attempt=$it begins")
        val shot = node.captureToImage().asAndroidBitmap()
        if (!shot.isOneColour()) {
            if (it > 0) System.err.println("DIAG RECOVERED at attempt=$it for $path")
            node.captureRoboImage(path)
            return
        }
        // DIAGNOSTIC (temporary): state of the view, then one remedy per attempt, logging which one recovers.
        val view = runCatching { (node.fetchSemanticsNode().root as? androidx.compose.ui.platform.ViewRootForTest)?.view }.getOrNull()
        System.err.println(
            "DIAG flat attempt=$it attached=${view?.isAttachedToWindow} focus=${view?.hasWindowFocus()} " +
                "vis=${view?.windowVisibility} size=${view?.width}x${view?.height} hw=${view?.isHardwareAccelerated} " +
                "layoutReq=${view?.isLayoutRequested} root=${view?.rootView?.javaClass?.simpleName} px0=${Integer.toHexString(shot.getPixel(0, 0))}",
        )
        when (it) {
            1 -> view?.invalidate()
            2 -> mainClock.advanceTimeByFrame()
            3 -> view?.rootView?.invalidate()
            4 -> view?.requestLayout()
            else -> Unit
        }
        Thread.sleep(pauseMillis)
    }
    error("nothing was drawn into $path after ${attempts * pauseMillis} ms: the capture was a single flat colour")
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
