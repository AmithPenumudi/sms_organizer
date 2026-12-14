package app.smsorganizer.feature.compose

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.Density
import app.smsorganizer.core.designsystem.SmsOrganizerTheme
import app.smsorganizer.core.designsystem.testing.captureWhenDrawn
import app.smsorganizer.core.model.Sim
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

/**
 * TC-UI-02 (docs/07 §3.12) for the new-message screen: light, dark, and font
 * scale 2.0, against baselines committed next to this test.
 *
 * Font scale 2.0 is where this screen breaks first, and for a different reason
 * than the conversation screen: the composer below holds a SIM chooser, a
 * growing text box and a button on one line, and above it a labelled recipient
 * field has to keep its label and its value apart.
 *
 * Dynamic colour is off, or the baseline would depend on the wallpaper of the
 * machine that recorded it. No clock is needed here: unlike the conversation
 * screen, nothing on this one is a time.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ComposeScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun newMessageInLightTheme() = capture("compose_light") { NewMessage(darkTheme = false) }

    @Test
    fun newMessageInDarkTheme() = capture("compose_dark") { NewMessage(darkTheme = true) }

    @Test
    fun newMessageAtDoubleFontScale() =
        capture("compose_font_scale_2") {
            val density = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = density.density, fontScale = 2f),
            ) {
                NewMessage(darkTheme = false)
            }
        }

    /** What the user sees having tapped New message, with nothing typed yet. */
    @Test
    fun emptyNewMessage() = capture("compose_empty") { NewMessage(darkTheme = false, state = ComposeUiState()) }

    @Composable
    private fun NewMessage(
        darkTheme: Boolean,
        state: ComposeUiState = SEEDED,
    ) {
        SmsOrganizerTheme(darkTheme = darkTheme, dynamicColor = false) {
            ComposeScreen(
                state = state,
                onBack = {},
                onRecipientChange = {},
                onDraftChange = {},
                onSelectSim = {},
                onSend = {},
            )
        }
    }

    private fun capture(
        name: String,
        content: @Composable () -> Unit,
    ) {
        compose.setContent(content)
        compose.captureWhenDrawn(compose.onRoot(), "src/test/screenshots/$name.png")
    }

    private companion object {
        /**
         * A `SENDTO` that has just landed (FR-M8), on a dual-SIM phone: both
         * boxes filled, the send button enabled, and the picker drawn. A
         * single-SIM baseline would leave the picker undrawn and prove nothing
         * about it. Synthetic, as CLAUDE.md requires.
         */
        val SEEDED =
            ComposeUiState(
                recipient = "+919876500000",
                draft = "Are you free this evening?",
                sims =
                    listOf(
                        Sim(subscriptionId = 3, displayName = "Jio", slotIndex = 0, colour = 0xFFD32F2F.toInt()),
                        Sim(subscriptionId = 8, displayName = "Airtel", slotIndex = 1, colour = 0xFF1976D2.toInt()),
                    ),
                sendingSubscriptionId = 3,
            )
    }
}
