package app.smsorganizer.core.classifier

import app.smsorganizer.core.model.Category
import app.smsorganizer.core.model.Classification
import app.smsorganizer.core.model.Reason
import app.smsorganizer.core.model.SmsInput

/**
 * Bumped whenever a rule or keyword change can alter the category a message would
 * get, so a stored classification can be told apart from a current one (docs/05 §10).
 */
const val CLASSIFIER_VERSION = 1

/** A user override is a fact, not a guess. */
private const val CONFIDENCE_CERTAIN = 1.0f

/** A saved contact, a `-P`/`-T`/`-G` header, an OTP, or a plain phone number. */
private const val CONFIDENCE_HIGH = 0.9f

/** A `-S` header, or a content score with a winner. */
private const val CONFIDENCE_MEDIUM = 0.7f

/** A content score that tied, or a sender shape we do not recognise at all. */
private const val CONFIDENCE_LOW = 0.5f

private val AMOUNT = Regex("""(?:rs\.?|inr\.?|₹)\s*[0-9][0-9,]*(?:\.[0-9]+)?""", RegexOption.IGNORE_CASE)

/** The four verbs docs/05 §6 names; a wider list would fire on marketing copy too. */
private val MONEY_VERB = Regex("""\b(?:debited|credited|paid|due)\b""", RegexOption.IGNORE_CASE)

private val MASKED_ACCOUNT = Regex("""\b[x*]{2,}[0-9]{3,}\b""", RegexOption.IGNORE_CASE)

/**
 * Characters allowed between an amount and a money verb for the pair to count as one
 * fact ("Rs 2,000 debited", "debited by Rs 2,000"). Wide enough for the clause that
 * usually sits between them, short enough that an amount in one sentence does not
 * pair with a verb in the next.
 */
private const val AMOUNT_VERB_WINDOW = 40

/**
 * The rules classifier: sender shape and keywords only, no model and no network
 * (docs/05-classification.md, ADR-0004).
 *
 * Cheap to construct and safe to share; it holds no per-message state.
 */
class Classifier {
    private val keywords = Keywords.DEFAULT

    /** Applies the decision order in docs/05 §3; the first rule that matches wins. */
    fun classify(input: SmsInput): Classification {
        val otp = OtpExtractor.extract(input.body)
        val override = input.senderOverride
        return when {
            override != null -> Classification(override, Reason.USER_OVERRIDE, CONFIDENCE_CERTAIN, otp)
            input.isContact -> Classification(Category.PERSONAL, Reason.CONTACT, CONFIDENCE_HIGH, otp)
            else -> bySender(SenderParser.parse(input.address), input.body.lowercase(), otp)
        }
    }

    private fun bySender(
        sender: ParsedSender,
        body: String,
        otp: String?,
    ): Classification {
        val dltCategory = sender.dltCategory
        return when {
            dltCategory != null -> {
                byDltSuffix(dltCategory, body, otp)
            }

            // An OTP is only ever sent by a business, so it outranks the content score
            // for a business sender and outranks the personal default for a phone number.
            otp != null && (sender.isBusiness || sender.isPhoneNumber) -> {
                Classification(Category.TRANSACTIONAL, Reason.CONTENT, CONFIDENCE_HIGH, otp)
            }

            sender.isBusiness -> {
                byContent(body)
            }

            sender.isPhoneNumber -> {
                Classification(Category.PERSONAL, Reason.PHONE_NUMBER, CONFIDENCE_HIGH, otp)
            }

            else -> {
                Classification(Category.PERSONAL, Reason.DEFAULT, CONFIDENCE_LOW, otp)
            }
        }
    }

    private fun byDltSuffix(
        dltCategory: DltCategory,
        body: String,
        otp: String?,
    ): Classification {
        val category =
            when (dltCategory) {
                DltCategory.P -> Category.PROMOTIONAL
                DltCategory.T, DltCategory.G -> Category.TRANSACTIONAL
                DltCategory.S -> serviceHeaderCategory(body, otp)
            }
        val confidence = if (dltCategory == DltCategory.S) CONFIDENCE_MEDIUM else CONFIDENCE_HIGH
        return Classification(category, Reason.DLT_SUFFIX, confidence, otp)
    }

    /**
     * A service (`-S`) header is allowed to carry a bill, a reminder or an OTP, and
     * hiding one of those in Promotional is the expensive mistake. So a `-S` message
     * only moves to Promotional when a strong marketing word appears with nothing
     * transactional beside it (docs/05 §3).
     */
    private fun serviceHeaderCategory(
        body: String,
        otp: String?,
    ): Category {
        val marketingOnly =
            otp == null &&
                body.containsAnyOf(keywords.promotionalStrong) &&
                !body.containsAnyOf(keywords.transactional)
        return if (marketingOnly) Category.PROMOTIONAL else Category.TRANSACTIONAL
    }

    /**
     * Keyword counts, the larger wins. A tie goes to Transactional: showing an offer
     * among the alerts is cheaper than hiding an alert among the offers (docs/05 §3).
     */
    private fun byContent(body: String): Classification {
        val promotional = body.countAnyOf(keywords.promotionalStrong) + body.countAnyOf(keywords.promotional)
        val transactional = body.countAnyOf(keywords.transactional) + bonuses(body)
        return Classification(
            category = if (promotional > transactional) Category.PROMOTIONAL else Category.TRANSACTIONAL,
            reason = Reason.CONTENT,
            confidence = if (promotional == transactional) CONFIDENCE_LOW else CONFIDENCE_MEDIUM,
        )
    }

    /** The two shapes docs/05 §6 weighs above a single keyword. */
    private fun bonuses(body: String): Int {
        val amountBonus = if (hasAmountNextToMoneyVerb(body)) keywords.amountNextToMoneyVerbBonus else 0
        val accountBonus = if (MASKED_ACCOUNT.containsMatchIn(body)) keywords.maskedAccountBonus else 0
        return amountBonus + accountBonus
    }
}

private fun hasAmountNextToMoneyVerb(body: String): Boolean {
    val amounts = AMOUNT.findAll(body).map { it.range }.toList()
    if (amounts.isEmpty()) return false
    return MONEY_VERB.findAll(body).any { verb ->
        amounts.any { amount -> charactersBetween(amount, verb.range) <= AMOUNT_VERB_WINDOW }
    }
}

/** Negative when the two ranges overlap, which still counts as adjacent. */
private fun charactersBetween(
    first: IntRange,
    second: IntRange,
): Int = if (first.last < second.first) second.first - first.last else first.first - second.last

private fun String.containsAnyOf(keywords: List<String>): Boolean = keywords.any { it in this }

private fun String.countAnyOf(keywords: List<String>): Int = keywords.count { it in this }
