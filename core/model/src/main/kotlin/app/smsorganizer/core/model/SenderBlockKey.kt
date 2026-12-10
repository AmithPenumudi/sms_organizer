package app.smsorganizer.core.model

/**
 * What kind of thing a blocked sender is, which is half of what identifies one
 * (FR-M12, step 1.6d).
 *
 * It exists because a sender's *name* alone does not say what was blocked. A
 * DLT brand may be digits -- the registered part of a header is `[A-Z0-9]{2,6}`
 * -- so `56767` can be a short code the user blocked and also the brand of
 * `AX-56767-T`, and those are two different senders. Matching on the name
 * without the kind would block the second because the first was blocked.
 *
 * Deliberately coarser than `SenderKind` in `core:classifier`, which has five
 * values: what matters to a block is whether the user blocked a *number* or a
 * *name*, and the classifier's finer distinctions (a header with a suffix
 * against one without, a short code against a long number) are already resolved
 * into the key itself.
 */
enum class SenderBlockKind {
    /**
     * A registered brand: `AX-HDFCBK-T`, `VM-HDFCBK`, or a bare `HDFCBK`. The
     * key is the brand alone, so every operator route to one brand is one
     * blocked sender (FR-M12).
     */
    BRAND,

    /** A phone number or a short code. The key is its digits. */
    NUMBER,

    /**
     * An address that is neither: empty, emoji, overlong, punctuation. Blocked
     * exactly as it arrived and matching nothing else, because there is no rule
     * to read it by -- and a sender nobody can parse is still a sender the user
     * may want silenced.
     */
    OTHER,
}

/**
 * The stored identity of a blocked sender (FR-M12): what was blocked, and what
 * kind of thing it is.
 *
 * Built by `SenderParser.blockKey` and by nothing else, so there is one notion
 * of who a sender is -- the same [value] a category override is stored against
 * (`04-data-storage.md` §3, `sender_profile.sender_key`).
 *
 * In `core:model` rather than beside the parser because the Blocked folder hands
 * these back to be unblocked, and a feature module cannot see
 * `core:classifier` (`03-code-structure.md` §1).
 */
data class SenderBlockKey(
    val kind: SenderBlockKind,
    val value: String,
)
