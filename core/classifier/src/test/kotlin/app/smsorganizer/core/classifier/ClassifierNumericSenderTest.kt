package app.smsorganizer.core.classifier

import app.smsorganizer.core.model.Category
import app.smsorganizer.core.model.Reason
import app.smsorganizer.core.model.SmsInput
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

/**
 * TC-CL-22 and TC-CL-23 (step 2.8m, ADR-0039): a sender that is a plain number has its text read, and the text decides
 * only when it is **decisive** -- the winning side leads by at least two signals. Otherwise it stays Personal, as
 * before.
 *
 * Every sender and body is invented. The senders have the shape of the real ones (eight digits, which is a phone
 * number to `SenderParser` and not a short code); none is a real sender (CLAUDE.md).
 *
 * The signal counts in the comments are the *distinct, longest-form* counts of `keywords.json` (docs/05 §6): one
 * phrase is one signal even when shorter keywords nest in it.
 */
class ClassifierNumericSenderTest {
    private val classifier = Classifier()

    private fun classify(
        address: String,
        body: String,
        isContact: Boolean = false,
        override: Category? = null,
    ) = classifier.classify(SmsInput(address, body, isContact, override))

    // ---- TC-CL-22: decisive content decides, and says so ----

    @Test
    fun `TC-CL-22 - a numeric sender whose text is clearly promotional is Promotional`() {
        // promotional: "flat off", "shop now" = 2; transactional: 0. Margin 2.
        val result = classify(NUMERIC, "Flat off on everything today, shop now")

        assertThat(result.category).isEqualTo(Category.PROMOTIONAL)
        assertThat(result.reason).isEqualTo(Reason.NUMBER_CONTENT)
        assertThat(result.confidence).isEqualTo(0.7f)
    }

    @Test
    fun `TC-CL-22 - a numeric sender whose text is clearly transactional is Transactional`() {
        // transactional: "bill", "statement" = 2; promotional: 0. Margin 2.
        val result = classify(NUMERIC, "Your bill statement is ready to view")

        assertThat(result.category).isEqualTo(Category.TRANSACTIONAL)
        assertThat(result.reason).isEqualTo(Reason.NUMBER_CONTENT)
        assertThat(result.confidence).isEqualTo(0.7f)
    }

    @Test
    fun `TC-CL-22 - a wider margin decides too`() {
        // promotional: "exclusive offer", "flat off", "shop now" = 3.
        val result = classify(NUMERIC, "Exclusive offer: flat off today, shop now")

        assertThat(result.category).isEqualTo(Category.PROMOTIONAL)
        assertThat(result.reason).isEqualTo(Reason.NUMBER_CONTENT)
    }

    @Test
    fun `TC-CL-22 - an amount beside a money verb counts for a numeric sender as it does for a business one`() {
        // transactional: "debited" = 1, plus the amount-next-to-a-money-verb bonus of 2 = 3. Without the bonus, 1.
        val result = classify(NUMERIC, "Rs 500 debited today")

        assertThat(result.category).isEqualTo(Category.TRANSACTIONAL)
        assertThat(result.reason).isEqualTo(Reason.NUMBER_CONTENT)
    }

    @Test
    fun `TC-CL-22 - a masked account counts for a numeric sender`() {
        // transactional: "a/c" = 1, plus the masked-account bonus of 1 = 2. Without the bonus, 1.
        val result = classify(NUMERIC, "Alert on a/c XX1234 today")

        assertThat(result.category).isEqualTo(Category.TRANSACTIONAL)
        assertThat(result.reason).isEqualTo(Reason.NUMBER_CONTENT)
    }

    // ---- TC-CL-23: the boundary, and what bounds the blast radius ----

    @Test
    fun `TC-CL-23 - a lead of one signal is not decisive, so the sender stays Personal as a phone number`() {
        // promotional: "shop now" = 1; transactional: 0. Margin 1.
        val promotional = classify(NUMERIC, "Come over, we can shop now")
        // transactional: "bill" = 1; promotional: 0. Margin 1.
        val transactional = classify(NUMERIC, "I paid the bill")

        for (result in listOf(promotional, transactional)) {
            assertThat(result.category).isEqualTo(Category.PERSONAL)
            assertThat(result.reason).isEqualTo(Reason.PHONE_NUMBER)
            assertThat(result.confidence).isEqualTo(0.9f)
        }
    }

    @Test
    fun `TC-CL-23 - no signal and a tie both stay Personal`() {
        // No keyword at all.
        val none = classify(NUMERIC, "See you at the station at six")
        // promotional: "shop now" = 1; transactional: "bill" = 1. Margin 0.
        val tied = classify(NUMERIC, "Shop now, bill later")

        for (result in listOf(none, tied)) {
            assertThat(result.category).isEqualTo(Category.PERSONAL)
            assertThat(result.reason).isEqualTo(Reason.PHONE_NUMBER)
        }
    }

    @Test
    fun `TC-CL-23 - opposing signals count against each other`() {
        // promotional: "flat off", "shop now" = 2; transactional: "bill" = 1. Margin 1: not decisive.
        val narrow = classify(NUMERIC, "Flat off, shop now, bill")
        // promotional: 2; transactional: 0 beside it only after dropping "bill": margin 2 decides.
        val wide = classify(NUMERIC, "Flat off, shop now")

        assertThat(narrow.category).isEqualTo(Category.PERSONAL)
        assertThat(wide.category).isEqualTo(Category.PROMOTIONAL)
    }

    @Test
    fun `TC-CL-23 - an ordinary person's message from a number stays Personal`() {
        // The message the ADR names as the case to protect: a friend's text that merely mentions money. No signal.
        val result = classify(NUMERIC, "your payment of 500 is done, thanks")

        assertThat(result.category).isEqualTo(Category.PERSONAL)
        assertThat(result.reason).isEqualTo(Reason.PHONE_NUMBER)
    }

    /**
     * **A known cost, pinned so it is visible if it ever changes:** a person who is not a saved contact and who
     * writes like a bill (two transactional signals) is filed as Transactional. ADR-0039 accepts this: it is the
     * price of reading a number's text at all, it is bounded by the saved-contact check, and the user can move the
     * sender back, which is a USER_OVERRIDE that outranks the text.
     */
    @Test
    fun `TC-CL-23 - known cost - a non-contact who writes like a bill is filed as Transactional`() {
        val result = classify(NUMERIC, "Hi, the bill statement is attached")

        assertThat(result.category).isEqualTo(Category.TRANSACTIONAL)
        assertThat(result.reason).isEqualTo(Reason.NUMBER_CONTENT)
    }

    @Test
    fun `TC-CL-23 - a saved contact is Personal whatever the text says`() {
        val result = classify(NUMERIC, "Exclusive offer: flat off today, shop now", isContact = true)

        assertThat(result.category).isEqualTo(Category.PERSONAL)
        assertThat(result.reason).isEqualTo(Reason.CONTACT)
    }

    @Test
    fun `TC-CL-23 - a user's choice for the sender outranks the text`() {
        val result = classify(NUMERIC, "Exclusive offer: flat off today, shop now", override = Category.PERSONAL)

        assertThat(result.category).isEqualTo(Category.PERSONAL)
        assertThat(result.reason).isEqualTo(Reason.USER_OVERRIDE)
    }

    @Test
    fun `TC-CL-23 - an OTP is still Transactional by its own rule, not by this one`() {
        val result = classify(NUMERIC, "123456 is your OTP, shop now")

        assertThat(result.category).isEqualTo(Category.TRANSACTIONAL)
        assertThat(result.reason).isEqualTo(Reason.CONTENT)
    }

    @Test
    fun `TC-CL-23 - an ordinary mobile number with a promotional text is scored like any numeric sender`() {
        // The rule is about the sender being a number, not about its length: a mobile number is a number too, and
        // the saved-contact check above is what keeps a friend out of it.
        val result = classify("+919876500000", "Exclusive offer: flat off today, shop now")

        assertThat(result.category).isEqualTo(Category.PROMOTIONAL)
        assertThat(result.reason).isEqualTo(Reason.NUMBER_CONTENT)
    }

    @Test
    fun `TC-CL-23 - business senders are unchanged`() {
        // A short code and a DLT header go through the business content rule: a tie there is Transactional.
        val shortCode = classify("56767", "Shop now, bill later")
        val header = classify("AX-BRAND", "Shop now, bill later")

        assertThat(shortCode.category).isEqualTo(Category.TRANSACTIONAL)
        assertThat(shortCode.reason).isEqualTo(Reason.CONTENT)
        assertThat(header.category).isEqualTo(Category.TRANSACTIONAL)
        assertThat(header.reason).isEqualTo(Reason.CONTENT)
    }

    /**
     * The decision order changed, so every stored label is stale (docs/05 §10): raising the version is what makes
     * every install re-scan once and re-decide the numeric senders it had filed under Personal. This pins the number
     * and nothing more; it cannot tell that a bump was needed, only that this one was made.
     */
    @Test
    fun `TC-CL-23 - the classifier version was raised for this change`() {
        assertThat(CLASSIFIER_VERSION).isEqualTo(3)
    }

    private companion object {
        /** Eight digits: a phone number to the parser, not a short code (3 to 6 digits). Invented. */
        const val NUMERIC = "51234567"
    }
}
