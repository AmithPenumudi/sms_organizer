package app.smsorganizer.feature.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.Density
import app.smsorganizer.core.designsystem.SmsOrganizerTheme
import app.smsorganizer.core.designsystem.testing.captureWhenDrawn
import app.smsorganizer.core.model.BlockedConversation
import app.smsorganizer.core.model.ConversationSummary
import app.smsorganizer.core.model.SenderBlockKey
import app.smsorganizer.core.model.SenderBlockKind
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

/**
 * TC-UI-07 (docs/07 §3.12): the Blocked folder in light, in dark, at font scale
 * 2.0, and with nothing in it, against baselines committed next to this test.
 *
 * Font scale 2.0 is what this screen breaks at, differently from the inbox: a
 * row is a name, two lines of message, a time, and a button beside all of it, so
 * the text and the button compete for the same width.
 *
 * Dynamic colour is off in all four, or the baseline would carry the host's
 * wallpaper palette and the comparison would depend on the machine that
 * recorded it. The clock is pinned for the reason the inbox's is: a row shows a
 * time.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BlockedScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun blockedInLightTheme() = capture("blocked_light") { Blocked(darkTheme = false) }

    @Test
    fun blockedInDarkTheme() = capture("blocked_dark") { Blocked(darkTheme = true) }

    @Test
    fun blockedAtDoubleFontScale() =
        capture("blocked_font_scale_2") {
            val density = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = density.density, fontScale = 2f),
            ) {
                Blocked(darkTheme = false)
            }
        }

    @Test
    fun nothingBlocked() = capture("blocked_empty") { Blocked(darkTheme = false, conversations = emptyList()) }

    @Composable
    private fun Blocked(
        darkTheme: Boolean,
        conversations: List<BlockedConversation> = SEEDED_BLOCKED,
    ) {
        SmsOrganizerTheme(darkTheme = darkTheme, dynamicColor = false) {
            BlockedScreen(
                state = BlockedUiState(conversations = conversations, isLoading = false),
                onEvent = {},
                now = NOW,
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
        /** 4 December 2026, 17:00 UTC. */
        const val NOW = 1_796_490_000_000L

        /**
         * Synthetic rows (CLAUDE.md), chosen to be the shapes this folder
         * actually holds: a promotional DLT brand, a 10-digit number nobody
         * saved, and a group thread every member of which is blocked -- whose
         * row rests on two keys.
         */
        val SEEDED_BLOCKED =
            listOf(
                BlockedConversation(
                    conversation =
                        ConversationSummary(
                            threadId = 1,
                            displayName = "VM-LOANXX-P",
                            snippet = "Pre-approved personal loan of Rs.5,00,000 at 10.5%. Apply now! T&C apply.",
                            timestamp = NOW - 40 * 60 * 1_000L,
                            isRead = true,
                        ),
                    senders = listOf(SenderBlockKey(SenderBlockKind.BRAND, "LOANXX")),
                ),
                BlockedConversation(
                    conversation =
                        ConversationSummary(
                            threadId = 2,
                            displayName = "+919876543210",
                            snippet = "Congratulations! You have won. Click http://example.invalid to claim",
                            timestamp = NOW - 28 * 60 * 60 * 1_000L,
                            isRead = false,
                        ),
                    senders = listOf(SenderBlockKey(SenderBlockKind.NUMBER, "9876543210")),
                ),
                BlockedConversation(
                    conversation =
                        ConversationSummary(
                            threadId = 3,
                            displayName = "+919876500000, +919876500001",
                            snippet = "",
                            timestamp = NOW - 11 * 24 * 60 * 60 * 1_000L,
                            isRead = true,
                        ),
                    senders =
                        listOf(
                            SenderBlockKey(SenderBlockKind.NUMBER, "9876500000"),
                            SenderBlockKey(SenderBlockKind.NUMBER, "9876500001"),
                        ),
                ),
            )
    }
}
