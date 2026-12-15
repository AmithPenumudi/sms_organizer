package app.smsorganizer.core.classifier

/**
 * A Google RBM agent address, `example_bank_ltd_ab12cd34_agent@rbm.goog` (ADR-0029, docs/05 §4.1).
 *
 * **The test is the domain, not a heuristic**: exactly one `@`, a non-empty local part, and a host that is
 * **exactly** `rbm.goog` (compared whole, case-insensitively), so `x@notrbm.goog`, `x@rbm.goog.evil.example`
 * and `x@evil.rbm.goog` are not agents. It cannot collide with a phone number, a DLT header or a short code,
 * none of which holds an `@`, and [SenderParser] only asks after every other shape declined the address.
 *
 * **Two forms of one address** (ADR-0030): the plain text, and its unpadded base32, which is how the thread's canonical
 * address
 * holds it. The encoded form is decoded ([Base32Text]) and the decoded text goes through the **same** host test:
 * recognition
 * adds no rule of its own, and a string that decodes to anything but an `...@rbm.goog` address is not an agent.
 */
internal object RbmAgent {
    /** The host of a Google RBM agent id. */
    private const val HOST = "rbm.goog"

    /**
     * `_ab12cd34_agent`: a generated id (six or more letters and digits) and the word `agent`, at the end.
     *
     * **The digit requirement is what tells an id token from a word**: it protects `_foodstuffs_agent`, a brand
     * whose name ends in a word. Do not simplify it to "six or more letters and digits" (docs/07 §3.1).
     */
    private val ID_SUFFIX = Regex("""_(?=[a-z0-9]*[0-9])[a-z0-9]{6,}_agent$""", RegexOption.IGNORE_CASE)

    /**
     * The agent [address] names, in either of the two forms Google Messages writes (ADR-0029, ADR-0030): the plain
     * `...@rbm.goog` the message's own `addr` row holds, and the unpadded base32 of that same text, which is what the
     * thread's canonical address holds. **Both are one sender**: the key is the plain address upper-cased, whichever
     * form
     * arrived, so a block or a move made from the inbox row is the key the label and the notification path look up.
     * [ParsedSender.raw] stays what arrived.
     */
    fun parse(address: String): ParsedSender? =
        agent(address, address.trim()) ?: Base32Text.decode(address.trim())?.let { agent(address, it) }

    /** [plain] is the address text, whichever form [raw] was in; the whole-host test is the only recognition. */
    private fun agent(
        raw: String,
        plain: String,
    ): ParsedSender? {
        val parts = plain.split('@')
        if (parts.size != 2 || parts[0].isEmpty() || !parts[1].equals(HOST, ignoreCase = true)) return null
        return ParsedSender(
            raw = raw,
            kind = SenderKind.RBM_AGENT,
            operatorPrefix = null,
            brand = null,
            dltCategory = null,
            senderKey = plain.uppercase(),
            displayName = nameOf(parts[0]),
        )
    }

    /**
     * The local part read as a name: a trailing `_<id>_agent` is dropped when it looks like the generated id
     * seen on the one agent observed, underscores become spaces, and each word is capitalised.
     *
     * **It fails soft**: nothing is dropped when the strip would leave nothing, and a result with no words is
     * null, so the caller shows the address, never a blank. **The suffix rule rests on a single observed id.**
     */
    private fun nameOf(local: String): String? {
        val stripped = local.replace(ID_SUFFIX, "").takeIf { it.any(Char::isLetterOrDigit) } ?: local
        return stripped
            .split('_')
            .filter { it.isNotEmpty() }
            .joinToString(" ") { word -> word.replaceFirstChar { it.uppercase() } }
            .takeIf { it.isNotBlank() }
    }
}
