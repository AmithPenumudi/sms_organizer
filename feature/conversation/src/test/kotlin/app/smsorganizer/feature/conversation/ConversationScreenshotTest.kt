package app.smsorganizer.feature.conversation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.Density
import app.smsorganizer.core.designsystem.SmsOrganizerTheme
import app.smsorganizer.core.model.Message
import app.smsorganizer.core.model.MessageBox
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import java.time.ZoneId

/**
 * TC-UI-02 (docs/07 §3.12): the conversation in light, in dark, and at font
 * scale 2.0, against baselines committed next to this test.
 *
 * TC-UI-02 asks for sent, failed and delivered. Sent, received and failed are
 * here; **delivered is not**, and cannot be until step 1.4 brings delivery
 * reports -- there is no column in the provider that says a message arrived
 * until we ask for a report when sending it. The baseline is re-recorded then.
 *
 * Font scale 2.0 is where a bubble breaks first: body text, a time and a
 * "Not sent" label share one bubble, and the bubble has a maximum width.
 *
 * Dynamic colour is off everywhere, and the zone is pinned to UTC. Either one
 * left floating would make the baseline depend on the machine that recorded it
 * -- the wallpaper palette in one case, which calendar day a message falls in
 * in the other.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ConversationScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun conversationInLightTheme() = capture("conversation_light") { Conversation(darkTheme = false) }

    @Test
    fun conversationInDarkTheme() = capture("conversation_dark") { Conversation(darkTheme = true) }

    @Test
    fun conversationAtDoubleFontScale() =
        capture("conversation_font_scale_2") {
            val density = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = density.density, fontScale = 2f),
            ) {
                Conversation(darkTheme = false)
            }
        }

    @Test
    fun emptyConversation() = capture("conversation_empty") { Conversation(darkTheme = false, messages = emptyList()) }

    @Composable
    private fun Conversation(
        darkTheme: Boolean,
        messages: List<Message> = SEEDED_MESSAGES,
    ) {
        SmsOrganizerTheme(darkTheme = darkTheme, dynamicColor = false) {
            ConversationScreen(
                state = ConversationUiState(title = "Sakura", messages = messages, isLoading = false),
                onBack = {},
                now = NOW,
                zone = UTC,
            )
        }
    }

    private fun capture(
        name: String,
        content: @Composable () -> Unit,
    ) {
        compose.setContent(content)
        compose.onRoot().captureRoboImage("src/test/screenshots/$name.png")
    }

    private companion object {
        val UTC: ZoneId = ZoneId.of("UTC")

        /** 5 December 2026, 17:00 UTC. */
        const val NOW = 1_796_490_000_000L

        /**
         * Synthetic messages (CLAUDE.md), chosen to put every state this screen
         * can draw on one screen: a "Yesterday" heading and a "Today" one,
         * received and sent bubbles either side, a failed send, and a body long
         * enough to wrap against the bubble's maximum width. A heading for an
         * older day carries a date instead, which `ConversationScreenTest`
         * covers -- it is the same separator with different words in it.
         */
        val SEEDED_MESSAGES =
            listOf(
                Message(
                    id = 1,
                    threadId = 7,
                    address = "+919876500000",
                    body = "Are we still on for dinner tomorrow? I can book the place near the station if you want.",
                    timestamp = 1_796_415_000_000L,
                    box = MessageBox.INBOX,
                    isRead = true,
                ),
                Message(
                    id = 2,
                    threadId = 7,
                    address = "+919876500000",
                    body = "Yes, book it",
                    timestamp = 1_796_415_600_000L,
                    box = MessageBox.SENT,
                    isRead = true,
                ),
                Message(
                    id = 3,
                    threadId = 7,
                    address = "+919876500000",
                    body = "Running late, start without me",
                    timestamp = 1_796_463_660_000L,
                    box = MessageBox.FAILED,
                    isRead = true,
                ),
                Message(
                    id = 4,
                    threadId = 7,
                    address = "+919876500000",
                    body = "No problem, see you soon",
                    timestamp = 1_796_472_900_000L,
                    box = MessageBox.INBOX,
                    isRead = true,
                ),
            )
    }
}
