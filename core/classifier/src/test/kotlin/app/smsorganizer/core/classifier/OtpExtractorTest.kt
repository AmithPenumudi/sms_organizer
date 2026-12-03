package app.smsorganizer.core.classifier

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Disabled
import org.junit.jupiter.api.Test

/**
 * Test IDs TC-OTP-01..12 from docs/07-testing.md §3.2, covering FR-S4.
 *
 * The hard part is not finding digits, it is refusing the wrong ones: an amount,
 * a year inside a date, or a masked account number must never be offered to the
 * user as a code to paste into a bank app.
 */
class OtpExtractorTest {
    @Test
    fun `TC-OTP-01 - code before the trigger word is found`() {
        assertThat(OtpExtractor.extract("482913 is your OTP for login. Do not share.")).isEqualTo("482913")
    }

    @Test
    fun `TC-OTP-02 - code after the trigger word is found`() {
        assertThat(OtpExtractor.extract("Your OTP is 4821")).isEqualTo("4821")
    }

    @Test
    fun `TC-OTP-03 - the amount in the same message is not mistaken for the code`() {
        assertThat(OtpExtractor.extract("OTP 482913 for txn of Rs 1500 at AMAZON")).isEqualTo("482913")
    }

    @Test
    fun `TC-OTP-04 - a debit alert with no trigger word yields nothing`() {
        assertThat(OtpExtractor.extract("Rs 2500 debited from A/c XX1234")).isNull()
    }

    @Test
    fun `TC-OTP-05 - an eight digit verification code is found`() {
        assertThat(OtpExtractor.extract("Use verification code 77881122 to sign in")).isEqualTo("77881122")
    }

    @Test
    fun `TC-OTP-06 - a year inside a date is not mistaken for the code`() {
        assertThat(OtpExtractor.extract("Your code is 1234. Valid till 12-12-2026")).isEqualTo("1234")
    }

    @Test
    fun `TC-OTP-07 - a Hinglish body is handled`() {
        assertThat(OtpExtractor.extract("aapka OTP 4821 hai")).isEqualTo("4821")
    }

    @Test
    fun `TC-OTP-08 - digits with no trigger word yield nothing`() {
        assertThat(OtpExtractor.extract("Meet at 1930 tomorrow")).isNull()
    }

    @Test
    fun `TC-OTP-09 - a masked card number is not mistaken for the code`() {
        // "PIN" is a trigger word, so this message gets as far as looking for
        // candidates; the mask must be what rules 9876 out.
        assertThat(OtpExtractor.extract("PIN reset successful for card XX9876")).isNull()
    }

    @Test
    @Disabled("TC-OTP-10 is scheduled for v1.1 (docs/07 §3.2); alphanumeric codes are not supported in v1")
    fun `TC-OTP-10 - an alphanumeric code is found`() {
        assertThat(OtpExtractor.extract("Your OTP is A1B2C3")).isEqualTo("A1B2C3")
    }

    @Test
    fun `TC-OTP-11 - bodies with nothing to find yield nothing instead of crashing`() {
        val noCode =
            listOf(
                "",
                "   ",
                "Your OTP is coming shortly",
                "Hungry? 60% off, use code TRYNEW",
                "otp",
                "code ".repeat(400),
            )

        for (body in noCode) {
            assertThat(OtpExtractor.extract(body)).isNull()
        }
    }

    @Test
    fun `TC-OTP-12 - an amount written with separators is not mistaken for the code`() {
        assertThat(OtpExtractor.extract("OTP 482913 for txn of Rs 1,500.00 at AMAZON")).isEqualTo("482913")
        assertThat(OtpExtractor.extract("Your login code 998877 for INR 25,000 transfer")).isEqualTo("998877")
    }
}
