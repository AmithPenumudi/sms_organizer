package app.smsorganizer.core.model

/**
 * Which notification channel a message belongs on, as a name three modules can
 * say (`02-architecture.md` §3.4, step 2.10).
 *
 * The channels themselves live in `core:notifications`, because they carry
 * Android types -- an importance, a string resource -- and nothing else may
 * depend on that module (docs/03 §1). But by step 2.10 three modules need to
 * name the same five things: `core:notifications` posts to them,
 * `core:datastore` stores which of them the user switched off (FR-S12), and
 * `feature:settings` draws a row per channel. So the *identity* is here, in the
 * module everything may see, and `MessageChannel` carries the Android half and
 * keys off this. The same move [ThemePreference] made in 1.8 and for the same
 * reason.
 *
 * **[id] is the string Android knows the channel by**, and it is defined here
 * rather than in `core:notifications` so there is exactly one place it is
 * written down. Changing one of these strings is not a rename: Android would
 * see a new channel, created with our starting importance, and the user's own
 * settings for the old one would be stranded on a channel nothing posts to.
 *
 * The *order* of the entries is not stored anywhere and is not load-bearing:
 * `core:datastore` stores [name], never the ordinal, by the rule 1.8 set for
 * [ThemePreference].
 */
enum class MessageChannelId(
    val id: String,
) {
    PERSONAL("personal"),
    OTP("otp"),
    TRANSACTIONAL("transactional"),
    PROMOTIONAL("promotional"),

    /**
     * The user's own outgoing message not going out (step 2.6c, ADR-0024).
     *
     * **Not in [switchable], and that is the decision of FR-S12, not an
     * oversight** -- see [switchable] for why.
     */
    SEND_FAILED("send_failed"),
    ;

    companion object {
        /**
         * The four channels the app offers a switch for (FR-S12).
         *
         * [SEND_FAILED] is missing on purpose. The other four suppress
         * information that arrived anyway and stays in the app: switch
         * Promotional off and the promotion is still in the Promotions tab,
         * waiting. A send failure is the opposite -- it is the app telling the
         * user that something *they* sent never reached anyone, and switched
         * off, the thread would look sent and they would learn of the failure
         * only when the other person says they never heard. It is the only
         * signal that something was **lost** rather than merely not announced,
         * and that asymmetry is why it is not offered.
         *
         * It stays a real Android channel all the same, so a user who genuinely
         * wants it silent can do that in the system's own settings (ADR-0041).
         * The app does not offer it as a choice; it does not take it away.
         *
         * Nothing enforces this list in the notify path, because nothing has to:
         * the switch is consulted only for a message that has *arrived*, and the
         * channel for an arriving message can only ever be one of these four.
         */
        val switchable: List<MessageChannelId> = listOf(PERSONAL, OTP, TRANSACTIONAL, PROMOTIONAL)

        /**
         * The channel a stored name refers to, or null for one no entry answers
         * to -- which is what a downgrade from a later version that added a
         * channel leaves in the stored set. Unknown names are dropped rather
         * than failing the read, by the same rule [ThemePreference] follows.
         */
        fun named(name: String?): MessageChannelId? = entries.firstOrNull { it.name == name }
    }
}
