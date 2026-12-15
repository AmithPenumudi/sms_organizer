package app.smsorganizer.core.designsystem.testing

import android.graphics.Bitmap
import android.graphics.Color
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import kotlin.concurrent.thread
import androidx.compose.ui.graphics.Color as ComposeColor

/**
 * The guard against a screenshot of a frame that was never drawn (docs/07 §3.12): a flat capture is refused and
 * waited out, a drawn one goes through, and **a screen that really draws nothing still fails** instead of being let
 * past.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ScreenshotCaptureTest {
    @get:Rule
    val compose = createComposeRule()

    private fun bitmap(vararg colours: Int): Bitmap =
        Bitmap.createBitmap(colours.size, 1, Bitmap.Config.ARGB_8888).also { b ->
            colours.forEachIndexed { x, c -> b.setPixel(x, 0, c) }
        }

    @Test
    fun `a bitmap of one colour is flat, however big`() {
        assertThat(bitmap(Color.WHITE, Color.WHITE, Color.WHITE).isOneColour()).isTrue()
    }

    @Test
    fun `a bitmap with a second colour anywhere is not flat`() {
        assertThat(bitmap(Color.WHITE, Color.WHITE, Color.BLACK).isOneColour()).isFalse()
        assertThat(bitmap(Color.BLACK, Color.WHITE, Color.WHITE).isOneColour()).isFalse()
    }

    @Test
    fun `an empty bitmap counts as flat`() {
        assertThat(
            Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888).also { it.setPixel(0, 0, 0) }.isOneColour(),
        ).isTrue()
    }

    @Test
    fun `a screen with something on it is captured at once`() {
        compose.setContent { Text("something is drawn here") }

        compose.captureWhenDrawn(
            compose.onRoot(),
            "build/tmp/screenshot-guard/drawn.png",
            attempts = 1,
            pauseMillis = 1,
        )
    }

    @Test
    fun `a screen that draws nothing fails, saying so, and is not let through`() {
        compose.setContent { Box(Modifier.fillMaxSize().background(ComposeColor.White)) }

        val thrown =
            runCatching {
                compose.captureWhenDrawn(
                    compose.onRoot(),
                    "build/tmp/screenshot-guard/blank.png",
                    attempts = 3,
                    pauseMillis = 1,
                )
            }.exceptionOrNull()

        assertThat(thrown).isInstanceOf(IllegalStateException::class.java)
        assertThat(thrown).hasMessageThat().contains("nothing was drawn")
        // What was tried, not how long: time is not the cause (docs/08 §7), and "after N ms" invites raising it.
        assertThat(thrown).hasMessageThat().contains("3 attempts")
        assertThat(thrown).hasMessageThat().contains("redraw request")
        assertThat(thrown).hasMessageThat().doesNotContain(" ms")
        assertThat(thrown).hasMessageThat().contains("blank.png")
    }

    /** The race itself: blank at first, drawn a moment later. The guard waits for it instead of capturing the blank. */
    @Test
    fun `a screen that is blank at first and drawn a moment later is waited for`() {
        var ready by mutableStateOf(false)
        compose.setContent {
            Box(Modifier.size(100.dp).background(ComposeColor.White)) { if (ready) Text("now drawn") }
        }
        thread {
            Thread.sleep(250)
            ready = true
        }

        compose.captureWhenDrawn(
            compose.onRoot(),
            "build/tmp/screenshot-guard/late.png",
            attempts = 50,
            pauseMillis = 50,
        )

        assertThat(ready).isTrue()
    }

    // ---- the retry loop, with the platform taken out (docs/08 §7: a frame that was never drawn is asked for, not
    // waited for) ----

    private val flat get() = bitmap(Color.WHITE, Color.WHITE)
    private val drawn get() = bitmap(Color.WHITE, Color.BLACK)

    /** Drives [firstDrawnAttempt] with a capture that is flat until [redraws] redraw requests have been made. */
    private class Scene(
        private val flat: Bitmap,
        private val drawn: Bitmap,
        private val drawnAfterRedraws: Int?,
    ) {
        var captures = 0
        var redraws = 0
        val sleeps = mutableListOf<Long>()

        fun run(
            attempts: Int,
            pause: Long = 7,
        ) = firstDrawnAttempt(
            attempts = attempts,
            pauseMillis = pause,
            capture = {
                captures++
                if (drawnAfterRedraws != null && redraws >= drawnAfterRedraws) drawn else flat
            },
            requestRedraw = { redraws++ },
            sleep = { sleeps += it },
        )
    }

    @Test
    fun `a screen that is drawn at once is taken at attempt 0 with no redraw and no wait`() {
        val scene = Scene(flat, drawn, drawnAfterRedraws = 0)

        assertThat(scene.run(attempts = 5)).isEqualTo(0)
        assertThat(scene.captures).isEqualTo(1)
        assertThat(scene.redraws).isEqualTo(0)
        assertThat(scene.sleeps).isEmpty()
    }

    /** The race itself, as measured: flat, and only a redraw request produces the frame. */
    @Test
    fun `a flat capture is answered with a redraw request, and the capture after it is taken`() {
        val scene = Scene(flat, drawn, drawnAfterRedraws = 1)

        assertThat(scene.run(attempts = 5)).isEqualTo(1)
        assertThat(scene.redraws).isEqualTo(1)
        assertThat(scene.captures).isEqualTo(2)
    }

    @Test
    fun `it keeps asking, once per flat capture, until the frame arrives`() {
        val scene = Scene(flat, drawn, drawnAfterRedraws = 3)

        assertThat(scene.run(attempts = 10)).isEqualTo(3)
        assertThat(scene.redraws).isEqualTo(3)
        assertThat(scene.sleeps).containsExactly(7L, 7L, 7L)
    }

    @Test
    fun `a screen that never draws gives up after exactly the attempts it was given -- both sides of the limit`() {
        val never = Scene(flat, drawn, drawnAfterRedraws = null)
        assertThat(never.run(attempts = 4)).isNull()
        assertThat(never.captures).isEqualTo(4)
        assertThat(never.redraws).isEqualTo(4)

        // drawn on the last attempt allowed (index 3) is accepted; one attempt fewer is not.
        assertThat(Scene(flat, drawn, drawnAfterRedraws = 3).run(attempts = 4)).isEqualTo(3)
        assertThat(Scene(flat, drawn, drawnAfterRedraws = 4).run(attempts = 4)).isNull()
    }

    @Test
    fun `no attempts means no capture and no answer`() {
        val scene = Scene(flat, drawn, drawnAfterRedraws = 0)

        assertThat(scene.run(attempts = 0)).isNull()
        assertThat(scene.captures).isEqualTo(0)
    }

    // ---- the platform half: the view is really found, and the request really reaches it ----

    /** A cast to the wrong type would make the redraw a silent no-op and the whole fix a placebo. */
    @Test
    fun `the view that hosts a composed screen is found, and is attached`() {
        compose.setContent { Text("something is drawn here") }

        val view = composeView(compose.onRoot())

        assertThat(view).isNotNull()
        assertThat(view!!.isAttachedToWindow).isTrue()
    }

    @Test
    fun `a redraw request invalidates the view and the root above it`() {
        val context =
            androidx.test.core.app.ApplicationProvider
                .getApplicationContext<android.content.Context>()
        val root = CountingGroup(context)
        val child = CountingView(context)
        root.addView(child)
        root.invalidations = 0
        child.invalidations = 0

        child.redraw()

        assertThat(child.invalidations).isAtLeast(1)
        assertThat(root.invalidations).isAtLeast(1)
    }

    /**
     * The wiring (R9): `captureWhenDrawn` must hand the redraw to the real view. A screen that never draws gives it
     * nothing to
     * wait for, and every extra frame the window draws while it gives up is a redraw it asked for -- an idle window
     * draws none.
     */
    @Test
    fun `a flat capture makes the real window draw again, once per attempt`() {
        compose.setContent { Box(Modifier.fillMaxSize().background(ComposeColor.White)) }
        compose.waitForIdle()
        var draws = 0
        val view = composeView(compose.onRoot())!!
        val listener = android.view.ViewTreeObserver.OnDrawListener { draws++ }
        view.viewTreeObserver.addOnDrawListener(listener)

        runCatching {
            compose.captureWhenDrawn(
                compose.onRoot(),
                "build/tmp/screenshot-guard/never.png",
                attempts = 4,
                pauseMillis = 1,
            )
        }

        view.viewTreeObserver.removeOnDrawListener(listener)
        assertThat(draws).isAtLeast(3)
    }

    private class CountingView(
        context: android.content.Context,
    ) : android.view.View(context) {
        var invalidations = 0

        override fun invalidate() {
            invalidations++
            super.invalidate()
        }
    }

    private class CountingGroup(
        context: android.content.Context,
    ) : android.widget.FrameLayout(context) {
        var invalidations = 0

        override fun invalidate() {
            invalidations++
            super.invalidate()
        }
    }
}
