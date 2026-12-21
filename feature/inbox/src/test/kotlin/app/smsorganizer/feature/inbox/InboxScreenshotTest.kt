package app.smsorganizer.feature.inbox

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.Density
import app.smsorganizer.core.designsystem.SmsOrganizerTheme
import app.smsorganizer.core.designsystem.testing.captureWhenDrawn
import app.smsorganizer.core.domain.ScanProgress
import app.smsorganizer.core.model.Category
import app.smsorganizer.core.model.ConversationSummary
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

/**
 * TC-UI-01 (docs/07 §3.12): the inbox in light, in dark, and at font scale 2.0,
 * against baselines committed next to this test.
 *
 * Font scale 2.0 is not vanity. NFR-7 asks for dynamic font size, and a
 * conversation row is where it breaks first: two lines of text, a time and a
 * dot in one row. The baseline is what makes a regression there visible.
 *
 * Dynamic colour is off in all three. It would otherwise pull the host's wallpaper
 * palette into the baseline and make the comparison depend on the machine.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class InboxScreenshotTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun inboxInLightTheme() = capture("inbox_light") { Inbox(darkTheme = false) }

    @Test
    fun inboxInDarkTheme() = capture("inbox_dark") { Inbox(darkTheme = true) }

    @Test
    fun inboxAtDoubleFontScale() =
        capture("inbox_font_scale_2") {
            val density = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density = density.density, fontScale = 2f),
            ) {
                // Promotions open, so the row has **scrolled** to the third tab:
                // three whole labels and their counts do not fit any phone at this
                // scale, and the baseline is what shows the row scrolling rather
                // than three crushed tabs (the owner's rule, step 2.2b).
                Inbox(
                    darkTheme = false,
                    tab = Category.PROMOTIONAL,
                    unreadByTab =
                        mapOf(
                            Category.PERSONAL to 2,
                            Category.TRANSACTIONAL to 14,
                            Category.PROMOTIONAL to 120,
                        ),
                )
            }
        }

    @Test
    fun emptyInbox() = capture("inbox_empty") { Inbox(darkTheme = false, conversations = emptyList()) }

    /**
     * The one thing step 1.6c puts on the screen (TC-DEL-01).
     *
     * A baseline of its own because the undo bar is the whole visible surface of
     * a delete: it is what tells the user something happened and the only way
     * back from it, and the four baselines above cannot see it -- a conversation
     * list looks the same whether or not a delete is pending, which is the
     * point. The deleted thread is missing from the list here, as it is on the
     * screen while the offer stands.
     */
    @Test
    fun inboxWithAPendingDelete() =
        capture("inbox_delete_undo") {
            Inbox(darkTheme = false, conversations = SEEDED_CONVERSATIONS.drop(1), pendingCount = 1)
        }

    /**
     * **TC-UI-08**: selection mode (step 1.7d).
     *
     * A baseline of its own for the reason the undo bar has one: it is a state
     * the other five cannot see. The bar is a different colour from the
     * inbox's own and one row is tinted, and both of those are the kind of
     * change a refactor makes silently -- a selected row that stopped being
     * tinted would pass every assertion in `InboxScreenTest`, because the
     * `selected` semantics it checks would still be there.
     */
    @Test
    fun inboxInSelectionMode() =
        capture("inbox_selection") {
            Inbox(darkTheme = false, selected = setOf(1L), canMove = true)
        }

    /**
     * **TC-SCAN-02** (step 2.2b): the first scan under way. The three tabs with
     * their unread counts, the Transactions tab open, and the progress bar with
     * its numbers. A baseline of its own because the tab row is on *every*
     * inbox now and the other baselines show it with nothing in it: a badge
     * that lost its colour, or a bar that stopped reaching the edge, is a change
     * only this one can see.
     */
    @Test
    fun inboxWhileTheScanRuns() =
        capture("inbox_scanning") {
            Inbox(
                darkTheme = false,
                tab = Category.TRANSACTIONAL,
                unreadByTab = mapOf(Category.PERSONAL to 2, Category.TRANSACTIONAL to 14, Category.PROMOTIONAL to 120),
                scan = ScanProgress(processed = 4_000, total = 10_000),
            )
        }

    /**
     * **TC-MOVE-01** (step 2.2c): right after a move. The conversation has left the
     * tab and the offer to take it back is on the screen. A baseline of its own
     * for the reason the delete's has one: the offer is the whole visible surface
     * of a move, and no other baseline can see it.
     */
    @Test
    fun inboxWithAMoveToUndo() =
        capture("inbox_move_undo") {
            Inbox(
                darkTheme = false,
                conversations = SEEDED_CONVERSATIONS.drop(1),
                moved = MovedNotice(Category.PROMOTIONAL),
            )
        }

    /**
     * **TC-PIN-01** (step 2.5a): a pinned conversation sorts to the top of its tab and carries a
     * pin. A baseline of its own because the mark is drawn in the row's right-hand column, which
     * is where the time and the unread dot compete for room at large font scales.
     */
    @Test
    fun inboxWithAPinnedConversation() =
        capture("inbox_pinned") {
            val pinned = SEEDED_CONVERSATIONS[2].copy(isPinned = true)
            Inbox(darkTheme = false, conversations = listOf(pinned) + SEEDED_CONVERSATIONS.filter { it.threadId != 3L })
        }

    /** A pinned, unread row at font scale 2: the pin, the time and the dot in one column. */
    @Test
    fun pinnedUnreadRowAtDoubleFontScale() =
        capture("inbox_pinned_font_scale_2") {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density = density.density, fontScale = 2f)) {
                Inbox(darkTheme = false, conversations = listOf(SEEDED_CONVERSATIONS[0].copy(isPinned = true)))
            }
        }

    /**
     * **TC-MUTE-01** (step 2.5b): the unread count on every row -- a count, a count over 99, a
     * muted row (mark, and a quieter badge that still counts), and a thread unread by the
     * provider's flag whose count could not be read (the dot).
     */
    @Test
    fun inboxWithUnreadCounts() =
        capture("inbox_unread_counts") {
            Inbox(
                darkTheme = false,
                conversations =
                    listOf(
                        SEEDED_CONVERSATIONS[0].copy(unreadCount = 3),
                        SEEDED_CONVERSATIONS[1].copy(isRead = false, unreadCount = 250),
                        SEEDED_CONVERSATIONS[2].copy(isRead = false, unreadCount = 12, isMuted = true, isPinned = true),
                        SEEDED_CONVERSATIONS[3],
                    ),
            )
        }

    /** A muted, pinned, unread row at font scale 2: the marks, the time and the badge in one column. */
    @Test
    fun mutedRowAtDoubleFontScale() =
        capture("inbox_muted_font_scale_2") {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density = density.density, fontScale = 2f)) {
                Inbox(
                    darkTheme = false,
                    conversations =
                        listOf(SEEDED_CONVERSATIONS[0].copy(isMuted = true, isPinned = true, unreadCount = 128)),
                )
            }
        }

    /**
     * **TC-ARCH-03** (step 2.5a): right after an archive. The conversation has left the list and
     * the offer to take it back is on the screen -- the whole visible surface of an archive.
     */
    @Test
    fun inboxWithAnArchiveToUndo() =
        capture("inbox_archive_undo") {
            Inbox(darkTheme = false, conversations = SEEDED_CONVERSATIONS.drop(1), archived = ArchivedNotice(1))
        }

    // ---- TC-UI-11 (step 2.8p): the dark half of the states that had only a light one. ----
    //
    // Which of these closes a *colour role* gap and which only a composition gap was measured, not
    // assumed, by mutating one role of the dark scheme at a time and reading which baselines fail:
    //
    //   inverseSurface -> the three undo snackbars here and Archived's, and nothing that existed
    //                     before. No dark baseline in this module contained a snackbar.
    //   error          -> inbox_scanning_dark and scheduled_list_dark, and nothing that existed
    //                     before. No dark baseline contained error-coloured text.
    //   secondaryContainer -> nine of these **and `inbox_dark`**, which already had it. So the
    //                     selection bar is *not* a new role: what inbox_selection_dark adds is the
    //                     composition -- a bar that replaces the top bar and a row tinted under it.
    //
    // The first draft of this comment claimed every state below was a role drawn in dark nowhere.
    // The secondaryContainer run disproved it, and the claim is narrowed to what the run supports.

    /**
     * The three undo snackbars in dark. They are separate captures rather than one because the
     * three carry different text and only one of them (move) also recolours the row behind it,
     * and a single capture would pin whichever happened to be chosen.
     */
    @Test
    fun inboxWithAPendingDeleteInDarkTheme() =
        capture("inbox_delete_undo_dark") {
            Inbox(darkTheme = true, conversations = SEEDED_CONVERSATIONS.drop(1), pendingCount = 1)
        }

    @Test
    fun inboxWithAnArchiveToUndoInDarkTheme() =
        capture("inbox_archive_undo_dark") {
            Inbox(darkTheme = true, conversations = SEEDED_CONVERSATIONS.drop(1), archived = ArchivedNotice(1))
        }

    @Test
    fun inboxWithAMoveToUndoInDarkTheme() =
        capture("inbox_move_undo_dark") {
            Inbox(
                darkTheme = true,
                conversations = SEEDED_CONVERSATIONS.drop(1),
                moved = MovedNotice(Category.PROMOTIONAL),
            )
        }

    /** Selection mode in dark: the bar is `secondaryContainer`, and the selected row is tinted with it. */
    @Test
    fun inboxInSelectionModeInDarkTheme() =
        capture("inbox_selection_dark") { Inbox(darkTheme = true, selected = setOf(1L), canMove = true) }

    /** The scan in dark: a determinate `primary` indicator over the tab row. */
    @Test
    fun inboxWhileTheScanRunsInDarkTheme() =
        capture("inbox_scanning_dark") {
            Inbox(
                darkTheme = true,
                unreadByTab = mapOf(Category.PERSONAL to 2, Category.TRANSACTIONAL to 14, Category.PROMOTIONAL to 120),
                scan = ScanProgress(processed = 4_000, total = 10_000),
            )
        }

    @Test
    fun inboxWithAPinnedConversationInDarkTheme() =
        capture("inbox_pinned_dark") {
            val pinned = SEEDED_CONVERSATIONS[2].copy(isPinned = true)
            Inbox(darkTheme = true, conversations = listOf(pinned) + SEEDED_CONVERSATIONS.filter { it.threadId != 3L })
        }

    /** The unread badges in dark, including the quieter muted one, which is the pair most alike in light. */
    @Test
    fun inboxWithUnreadCountsInDarkTheme() =
        capture("inbox_unread_counts_dark") {
            Inbox(
                darkTheme = true,
                conversations =
                    listOf(
                        SEEDED_CONVERSATIONS[0].copy(unreadCount = 3),
                        SEEDED_CONVERSATIONS[1].copy(isRead = false, unreadCount = 250),
                        SEEDED_CONVERSATIONS[2].copy(isRead = false, unreadCount = 12, isMuted = true, isPinned = true),
                        SEEDED_CONVERSATIONS[3],
                    ),
            )
        }

    @Composable
    private fun Inbox(
        darkTheme: Boolean,
        conversations: List<ConversationSummary> = SEEDED_CONVERSATIONS,
        pendingCount: Int = 0,
        selected: Set<Long> = emptySet(),
        tab: Category = Category.PERSONAL,
        unreadByTab: Map<Category, Int> = emptyMap(),
        scan: ScanProgress? = null,
        moved: MovedNotice? = null,
        canMove: Boolean = false,
        archived: ArchivedNotice? = null,
    ) {
        SmsOrganizerTheme(darkTheme = darkTheme, dynamicColor = false) {
            InboxScreen(
                state =
                    InboxUiState(
                        conversations = conversations,
                        isLoading = false,
                        pendingCount = pendingCount,
                        selected = selected,
                        tab = tab,
                        unreadByTab = unreadByTab,
                        scan = scan,
                        moved = moved,
                        canMoveSelection = canMove,
                        archived = archived,
                    ),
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
         * Synthetic rows (CLAUDE.md), chosen to cover what an Indian inbox looks
         * like: a DLT transactional sender, a promotional one, a saved contact,
         * an unread OTP, and a long snippet that has to wrap and truncate.
         */
        val SEEDED_CONVERSATIONS =
            listOf(
                ConversationSummary(
                    threadId = 1,
                    displayName = "AX-HDFCBK-T",
                    snippet = "Rs.2,499.00 debited from a/c XX1234 on 04-12-26 to AMAZON. Not you? Call 18002586161.",
                    timestamp = NOW - 20 * 60 * 1_000L,
                    isRead = false,
                ),
                ConversationSummary(
                    threadId = 2,
                    displayName = "Sakura",
                    snippet = "See you at 7",
                    timestamp = NOW - 3 * 60 * 60 * 1_000L,
                    isRead = true,
                ),
                ConversationSummary(
                    threadId = 3,
                    displayName = "JD-SWIGGY-P",
                    snippet = "FLAT 60% OFF on your next 3 orders. Use code EAT60. T&C apply.",
                    timestamp = NOW - 30 * 60 * 60 * 1_000L,
                    isRead = true,
                ),
                ConversationSummary(
                    threadId = 4,
                    displayName = "VM-ICICIB-T",
                    snippet = "123456 is your OTP for a transaction of Rs.1,000. Valid for 10 minutes. Do not share.",
                    timestamp = NOW - 9 * 24 * 60 * 60 * 1_000L,
                    isRead = false,
                ),
                ConversationSummary(
                    threadId = 5,
                    displayName = "",
                    snippet = "Thanks!",
                    timestamp = NOW - 400L * 24 * 60 * 60 * 1_000L,
                    isRead = true,
                ),
            )
    }
}
