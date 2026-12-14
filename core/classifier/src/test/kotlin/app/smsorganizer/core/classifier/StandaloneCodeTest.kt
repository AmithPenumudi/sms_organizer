package app.smsorganizer.core.classifier

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

/**
 * "Is this message only a code?" (ADR-0021): the predicate auto-clean deletes on.
 * Each case is a message a user would be upset to lose, or one auto-clean exists to
 * clear -- every row here is synthetic (CLAUDE.md).
 */
class StandaloneCodeTest {
    private fun only(body: String) = StandaloneCode.isOnlyACode(body)

    // ---- what is only a code ----

    @Test
    fun `a bare bank code is only a code`() {
        assertThat(only("482913 is your OTP for HDFC Bank. Do not share.")).isTrue()
    }

    @Test
    fun `a login code is only a code`() {
        assertThat(only("Your login code is 4821. It expires in 5 minutes.")).isTrue()
    }

    @Test
    fun `a Hinglish code is only a code`() {
        assertThat(only("aapka OTP 4821 hai. Kisi se share na karein.")).isTrue()
    }

    @Test
    fun `a message holds a record when it has an amount, a masked account or a transaction word, code or not`() {
        assertThat(StandaloneCode.holdsARecord("Rs 500 debited from a/c XX1234")).isTrue()
        assertThat(StandaloneCode.holdsARecord("Pre-approved loan of Rs.5,00,000. Apply now")).isTrue()
        assertThat(StandaloneCode.holdsARecord("Card ****1234 was used")).isTrue()
        assertThat(StandaloneCode.holdsARecord("Your payment is due")).isTrue()
        assertThat(StandaloneCode.holdsARecord("Flat 60% off, shop now")).isFalse()
        assertThat(StandaloneCode.holdsARecord("482913 is your OTP")).isFalse()
    }

    // ---- what is a code and also something to keep ----

    /** docs/05 §5's own corpus row. */
    @Test
    fun `a code for a transaction with an amount is kept`() {
        assertThat(only("OTP 482913 for txn of Rs 1500")).isFalse()
    }

    @Test
    fun `a code with a debit alert is kept`() {
        assertThat(only("Your OTP is 123456 and your a/c XX1234 was debited Rs 5,000")).isFalse()
    }

    @Test
    fun `each amount spelling is an amount`() {
        for (amount in listOf(
            "Rs 99",
            "Rs.99",
            "INR 99",
            "INR99",
            "₹99",
            "₹ 99",
            "99 rupees",
            "99 Rs",
            "\$5",
            "USD 5",
        )) {
            assertThat(only("482913 is your OTP, $amount")).isFalse()
        }
    }

    @Test
    fun `a masked account alone keeps the message`() {
        for (mask in listOf("XX1234", "xxxx4321", "****1234", "X1234")) {
            assertThat(only("482913 is your OTP for card $mask")).isFalse()
        }
    }

    @Test
    fun `any transaction word alone keeps the message`() {
        for (word in listOf(
            "debited",
            "credited",
            "balance",
            "a/c",
            "account",
            "txn",
            "transaction",
            "payment",
            "UPI",
            "EMI",
            "purchase",
            "transfer",
        )) {
            assertThat(only("482913 is your OTP, $word")).isFalse()
        }
    }

    @Test
    fun `a message with no code is not a code, whatever else it holds`() {
        assertThat(only("Rs 500 debited from a/c XX1234")).isFalse()
        assertThat(only("See you at 7")).isFalse()
        assertThat(only("")).isFalse()
    }

    /** The reverse of the amount rule: a number that is not money does not keep a message. */
    @Test
    fun `a year or a time next to a code does not keep it`() {
        assertThat(only("482913 is your OTP. Valid till 5 minutes from 2026")).isTrue()
    }
}
