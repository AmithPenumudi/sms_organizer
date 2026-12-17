package app.smsorganizer.core.classifier

import app.smsorganizer.core.model.Category
import app.smsorganizer.core.model.Reason
import app.smsorganizer.core.model.SmsInput
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

/**
 * Test IDs TC-CL-01..17 from docs/07-testing.md §3.3, covering FR-S1 and FR-S3.
 * TC-CL-16 (accuracy on the real labelled corpus) belongs to step 0.3b, which
 * needs a corpus that lives outside git.
 */
class ClassifierTest {
    private val classifier = Classifier()

    private fun classify(
        address: String,
        body: String,
        isContact: Boolean = false,
        override: Category? = null,
    ) = classifier.classify(SmsInput(address, body, isContact, override))

    @Test
    fun `TC-CL-01 - P suffix is promotional even when the body reads transactional`() {
        val result = classify("AD-BRAND-P", "Rs 500 credited as cashback")

        assertThat(result.category).isEqualTo(Category.PROMOTIONAL)
        assertThat(result.reason).isEqualTo(Reason.DLT_SUFFIX)
    }

    @Test
    fun `TC-CL-02 - T suffix is transactional even when the body reads promotional`() {
        val result = classify("AX-HDFCBK-T", "Flat 50% off")

        assertThat(result.category).isEqualTo(Category.TRANSACTIONAL)
        assertThat(result.reason).isEqualTo(Reason.DLT_SUFFIX)
    }

    @Test
    fun `TC-CL-03 - G suffix for government is transactional`() {
        val result = classify("JD-GOVTIN-G", "Your certificate is ready for download")

        assertThat(result.category).isEqualTo(Category.TRANSACTIONAL)
        assertThat(result.reason).isEqualTo(Reason.DLT_SUFFIX)
    }

    @Test
    fun `TC-CL-04 - S suffix carrying a bill is transactional`() {
        assertThat(classify("VM-AIRTEL-S", "Your bill of Rs 499 is due on 5 Dec").category)
            .isEqualTo(Category.TRANSACTIONAL)
    }

    @Test
    fun `TC-CL-05 - S suffix that is pure marketing is promotional`() {
        assertThat(classify("VM-MYNTRA-S", "Mega sale! Flat 70% off, shop now bit.ly/x").category)
            .isEqualTo(Category.PROMOTIONAL)
    }

    @Test
    fun `TC-CL-06 - S suffix carrying an OTP is transactional and the code is extracted`() {
        val result = classify("VM-MYNTRA-S", "Your OTP is 1234")

        assertThat(result.category).isEqualTo(Category.TRANSACTIONAL)
        assertThat(result.otp).isEqualTo("1234")
    }

    @Test
    fun `TC-CL-07 - business sender with no suffix is judged on content`() {
        val result = classify("HDFCBK", "Rs 2,000 debited from a/c XX1234")

        assertThat(result.category).isEqualTo(Category.TRANSACTIONAL)
        assertThat(result.reason).isEqualTo(Reason.CONTENT)
    }

    @Test
    fun `TC-CL-08 - promotional content from a suffixless business sender`() {
        val result = classify("SWIGGY", "Hungry? 60% off, use code TRYNEW")

        assertThat(result.category).isEqualTo(Category.PROMOTIONAL)
        assertThat(result.reason).isEqualTo(Reason.CONTENT)
    }

    @Test
    fun `TC-CL-09 - a tie goes to transactional rather than hiding the message`() {
        assertThat(classify("ABCDEF", "Hello").category).isEqualTo(Category.TRANSACTIONAL)
    }

    @Test
    fun `TC-CL-10 - a phone number with no code is personal`() {
        val result = classify("+919876543210", "Coming home late")

        assertThat(result.category).isEqualTo(Category.PERSONAL)
        assertThat(result.reason).isEqualTo(Reason.PHONE_NUMBER)
    }

    @Test
    fun `TC-CL-11 - a phone number carrying an OTP is transactional`() {
        val result = classify("+919876543210", "Your OTP is 556677")

        assertThat(result.category).isEqualTo(Category.TRANSACTIONAL)
        assertThat(result.otp).isEqualTo("556677")
    }

    @Test
    fun `TC-CL-12 - a saved contact outranks the DLT suffix`() {
        val result = classify("AD-BRAND-P", "Flat 70% off, shop now", isContact = true)

        assertThat(result.category).isEqualTo(Category.PERSONAL)
        assertThat(result.reason).isEqualTo(Reason.CONTACT)
    }

    @Test
    fun `TC-CL-13 - a user override outranks everything`() {
        val result = classify("AX-HDFCBK-T", "Rs 2000 debited", override = Category.PROMOTIONAL)

        assertThat(result.category).isEqualTo(Category.PROMOTIONAL)
        assertThat(result.reason).isEqualTo(Reason.USER_OVERRIDE)
    }

    @Test
    fun `TC-CL-14 - a short code pushing a recharge offer is promotional`() {
        assertThat(classify("56767", "Recharge now and get 2GB free").category)
            .isEqualTo(Category.PROMOTIONAL)
    }

    @Test
    fun `TC-CL-15 - every row of the committed synthetic corpus still matches`() {
        // The regression gate from docs/05 §9: this corpus must stay at 100 %.
        // A keyword change that breaks a real sender shows up here first.
        val rows = GoldenCorpus.load()
        assertThat(rows).isNotEmpty()

        val mismatches =
            rows.filter { row ->
                val result = classifier.classify(SmsInput(row.address, row.body))
                result.category != row.expectedCategory || result.otp != row.expectedOtp
            }

        assertThat(mismatches.map { "${it.address} | ${it.body.take(40)}" }).isEmpty()
    }

    @Test
    fun `TC-CL-17 - ten thousand messages classify in under two seconds`() {
        val rows = GoldenCorpus.load()
        val inputs =
            List(10_000) { index ->
                val row = rows[index % rows.size]
                SmsInput(row.address, row.body)
            }

        val startNanos = System.nanoTime()
        for (input in inputs) {
            classifier.classify(input)
        }
        val elapsedMillis = (System.nanoTime() - startNanos) / 1_000_000

        // NFR-4 budgets 5 ms per message; 2 s for 10,000 is 0.2 ms each, so this
        // has room to spare and still catches a catastrophic regression such as
        // recompiling a regex per message.
        assertThat(elapsedMillis).isLessThan(2_000L)
    }

    @Test
    fun `TC-CL-18 - an OTP from a sender shape we do not recognise is still transactional`() {
        // SBIBANKING is 10 characters, so it is past BARE_BRAND's 3-9 and parses
        // as UNKNOWN. An OTP is never a personal message, whatever the sender
        // looks like, so the code must outrank the sender shape.
        val result = classify("SBIBANKING", "123456 is your OTP for login")

        assertThat(result.category).isEqualTo(Category.TRANSACTIONAL)
        assertThat(result.otp).isEqualTo("123456")
    }

    @Test
    fun `TC-CL-19 - one phrase is one signal even when shorter keywords nest inside it`() {
        // "exclusive offer" also contains the keywords "offer" and "exclusive",
        // which scored 3 against the single transactional "bill" and hid a bill
        // in Promotional. One phrase must count once (docs/05 §6).
        val result = classify("BIGBAZ", "Exclusive offer! Your bill is ready.")

        assertThat(result.category).isEqualTo(Category.TRANSACTIONAL)
    }

    @Test
    fun `TC-CL-20 - a corpus body containing a newline loads as one row`() {
        val rows = GoldenCorpus.load()

        val multiline = rows.filter { "\n" in it.body }
        assertThat(multiline).isNotEmpty()
        assertThat(multiline.map { it.expectedCategory }).doesNotContain(null)
    }

    @Test
    fun `TC-CL-21 - an operator's own expiry notice is transactional despite a recharge CTA`() {
        // "recharge now" appears in genuine service notices as well as in upsells,
        // so it must not on its own push a -S header into Promotional: the user
        // would miss their own phone being cut off.
        val result = classify("VM-JIO-S", "Your plan expires on 08-Dec-26. Recharge now to avoid interruption.")

        assertThat(result.category).isEqualTo(Category.TRANSACTIONAL)
    }

    // ---- RBM agents (ADR-0029): a business sender, so what the message says decides ----

    private val agent = "example_bank_ltd_ab12cd34_agent@rbm.goog"

    @Test
    fun `an agent's debit message is transactional by its content`() {
        val result = classify(agent, "Rs 2,500 debited from a/c XX1234. Avl bal Rs 10,000")

        assertThat(result.category).isEqualTo(Category.TRANSACTIONAL)
        assertThat(result.reason).isEqualTo(Reason.CONTENT)
    }

    @Test
    fun `an agent's promotion is promotional`() {
        val result = classify(agent, "Mega sale! Get 50% off today only. Shop now and save big")

        assertThat(result.category).isEqualTo(Category.PROMOTIONAL)
    }

    @Test
    fun `an agent's one-time code is transactional`() {
        val result = classify(agent, "Your OTP is 482915. Do not share it.")

        assertThat(result.category).isEqualTo(Category.TRANSACTIONAL)
        assertThat(result.otp).isEqualTo("482915")
    }

    @Test
    fun `the user's choice for an agent outranks its content`() {
        val result = classify(agent, "Rs 2,500 debited from a/c XX1234", override = Category.PROMOTIONAL)

        assertThat(result.category).isEqualTo(Category.PROMOTIONAL)
        assertThat(result.reason).isEqualTo(Reason.USER_OVERRIDE)
    }

    @Test
    fun `a saved contact is personal even if its address is an agent id`() {
        val result = classify(agent, "Rs 2,500 debited from a/c XX1234", isContact = true)

        assertThat(result.category).isEqualTo(Category.PERSONAL)
        assertThat(result.reason).isEqualTo(Reason.CONTACT)
    }

    /** The thread's canonical form of the same agent is classified as that agent (ADR-0030). */
    @Test
    fun `an agent's encoded address is classified like its plain one`() {
        val encoded = "mv4gc3lqnrsv6ytbnzvv63dumrpwcyrrgjrwimzul5qwozlooraheytnfztw633h"

        val result = classify(encoded, "Rs 2,500 debited from a/c XX1234. Avl bal Rs 10,000")

        assertThat(result.category).isEqualTo(Category.TRANSACTIONAL)
        assertThat(result.reason).isEqualTo(Reason.CONTENT)
    }

    /**
     * The sender kind still matters. It used to be shown with a debit text (a phone number was Personal whatever it
     * said); since step 2.8m a decisive text from a number is read (ClassifierNumericSenderTest), so the difference
     * now shows on a text that is **not** decisive: a tie is a person's from a phone number, and Transactional from
     * an agent, whose tie rule is the business one (docs/05 §3).
     */
    @Test
    fun `the same undecided text is a person's from a phone number and Transactional from an agent`() {
        val body = "Shop now, bill later"

        assertThat(classify("+919876543210", body).category).isEqualTo(Category.PERSONAL)
        assertThat(classify(agent, body).category).isEqualTo(Category.TRANSACTIONAL)
    }
}
