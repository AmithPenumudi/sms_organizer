package app.smsorganizer.core.classifier

/**
 * Finds the one-time password in a message body, or returns null.
 *
 * The algorithm is docs/05-classification.md §5: a trigger word must be present,
 * then standalone 4-8 digit runs become candidates, then the candidate nearest
 * the first trigger wins.
 *
 * Being wrong here is worse than being silent. A false positive puts a number on
 * the user's clipboard and in a notification action labelled "Copy OTP", so an
 * amount, a year or a masked account number offered as a code is a trap. Every
 * exclusion below exists because of a specific way that goes wrong.
 *
 * Pure function: no I/O, no Android types, never throws.
 */
object OtpExtractor {
    private const val MIN_OTP_DIGITS = 4
    private const val MAX_OTP_DIGITS = 8

    /**
     * Without one of these the message is not about a code at all, which is what
     * keeps "Meet at 1930 tomorrow" from being read as a code.
     *
     * `pin` and `code` are deliberately loose: they catch real senders, and the
     * candidate exclusions below are what stop them over-matching.
     */
    private val TRIGGER =
        Regex(
            """\b(otp|one[ -]time[ -]password|verification code|security code|login code|passcode|pin|code)\b""",
            RegexOption.IGNORE_CASE,
        )

    /**
     * A run of 4-8 digits that is not glued to a letter or another digit. The
     * lookarounds are what exclude a masked account (`XX1234`), part of a longer
     * reference number, and the digits inside an alphanumeric token.
     */
    private val CANDIDATE = Regex("""(?<![0-9A-Za-z])[0-9]{$MIN_OTP_DIGITS,$MAX_OTP_DIGITS}(?![0-9A-Za-z])""")

    /** `Rs 1500`, `INR 1500`, `₹1500`, `Rs. 1500` — an amount, not a code. */
    private val CURRENCY_BEFORE = Regex("""(rs\.?|inr\.?|₹)\s*$""", RegexOption.IGNORE_CASE)

    /** Digits then a date separator, as in the `12-12-` of `12-12-2026`. */
    private val DATE_SEPARATOR_BEFORE = Regex("""[0-9]\s*[-/.]\s*$""")

    /** A date separator then digits, as in the `-12-12` of `2026-12-12`. */
    private val DATE_SEPARATOR_AFTER = Regex("""^\s*[-/.]\s*[0-9]""")

    fun extract(body: String): String? {
        val trigger = TRIGGER.find(body) ?: return null

        return CANDIDATE
            .findAll(body)
            .filterNot { isAmount(body, it) }
            .filterNot { isYearInDate(body, it) }
            // Several codes in one body is rare, but "OTP 482913 for txn of Rs
            // 1500" shows why proximity rather than position has to decide.
            .minByOrNull { distanceTo(trigger, it) }
            ?.value
    }

    private fun isAmount(
        body: String,
        candidate: MatchResult,
    ): Boolean = CURRENCY_BEFORE.containsMatchIn(body.substring(0, candidate.range.first))

    private fun isYearInDate(
        body: String,
        candidate: MatchResult,
    ): Boolean {
        val before = body.substring(0, candidate.range.first)
        val after = body.substring(candidate.range.last + 1)
        return DATE_SEPARATOR_BEFORE.containsMatchIn(before) || DATE_SEPARATOR_AFTER.containsMatchIn(after)
    }

    /**
     * Distance from the trigger word to the candidate, measured to whichever end
     * of the trigger is nearer, so a code just before the trigger
     * ("482913 is your OTP") is as close as one just after it.
     */
    private fun distanceTo(
        trigger: MatchResult,
        candidate: MatchResult,
    ): Int {
        val toStart = kotlin.math.abs(candidate.range.first - trigger.range.first)
        val toEnd = kotlin.math.abs(candidate.range.first - trigger.range.last)
        return minOf(toStart, toEnd)
    }
}
