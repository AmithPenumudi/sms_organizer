package app.smsorganizer.core.classifier

/**
 * Whether a message is **only** a one-time code (ADR-0021, step 2.3c): it holds a
 * code, and it holds nothing else worth keeping -- no amount, no masked account, no
 * transaction words.
 *
 * Auto-clean (FR-S8) deletes on this. `OtpExtractor.extract(body) != null` is the
 * wrong test for deletion: docs/05 §5's own corpus has "OTP 482913 for txn of Rs
 * 1500", and "Your OTP is 123456 and your a/c XX1234 was debited Rs 5,000" is both
 * a code and the only record of a transaction. **Every doubt answers false**: a
 * message kept is a few bytes, a message deleted is gone. So this matches few
 * messages in an Indian inbox, because so many codes arrive with an amount, and a
 * low match count is the conservative direction working, not a bug to widen.
 *
 * Pure function, no I/O.
 */
object StandaloneCode {
    fun isOnlyACode(body: String): Boolean = OtpExtractor.extract(body) != null && !holdsARecord(body)

    /**
     * Whether the message is also a record of something: an amount, a masked account or a
     * transaction word. What auto-clean's promotions switch asks too -- a promotional
     * label is a guess about a sender, and a bill reminder filed under it is not marketing.
     */
    fun holdsARecord(body: String): Boolean =
        AMOUNT.containsMatchIn(body) || ACCOUNT_MASK.containsMatchIn(body) || TRANSACTION_WORDS.containsMatchIn(body)

    /** A currency marker beside a number, either way round: `Rs 1500`, `INR1,500`, `₹ 99`, `$5`, `500 rupees`. */
    private val AMOUNT =
        Regex(
            """((rs\.?|inr\.?|rupees?|usd|eur|gbp|₹|[$€£])\s*[0-9])|([0-9]\s*(rs\b|inr\b|rupees?\b|usd\b))""",
            RegexOption.IGNORE_CASE,
        )

    /** A masked account or card: `XX1234`, `xxxx4321`, `****1234`, `A/c *1234`. */
    private val ACCOUNT_MASK = Regex("""(?<![0-9A-Za-z])[x*]{1,}[0-9]{3,}""", RegexOption.IGNORE_CASE)

    /** Words that say the message is also a record of something that happened. */
    private val TRANSACTION_WORDS =
        Regex(
            """\b(debit(ed)?|credit(ed)?|withdraw(n|al)?|balance|a/c|acct|account|txn|transaction|""" +
                """purchase|purchased|spent|paid|payment|transfer(red)?|upi|emi|ref(erence)?\s*(no|number)?)\b""",
            RegexOption.IGNORE_CASE,
        )
}
