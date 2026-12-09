package app.smsorganizer.core.domain

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

/**
 * [holdsOneTimeCode] (TC-FWD-02, step 1.7a).
 *
 * Four cases and no more: what an OTP *is* belongs to `OtpExtractor` and is
 * tested by TC-OTP-01..10 over forty-odd real shapes of Indian message. What is
 * left to say here is that this asks that question and not a different one --
 * so the two tests that matter are a body with a code and a body whose digits
 * are an amount, which is the first thing a hand-rolled "does it contain four
 * digits" would get wrong.
 *
 * Every body is synthetic (CLAUDE.md).
 */
class SensitiveBodyTest {
    @Test
    fun `a body holding a one-time code is sensitive`() {
        assertThat(holdsOneTimeCode("482913 is your OTP for HDFC Bank. Do not share.")).isTrue()
    }

    @Test
    fun `an ordinary message is not sensitive`() {
        assertThat(holdsOneTimeCode("Dinner at 7?")).isFalse()
    }

    /**
     * The case that stops this being "are there digits in it". An amount is
     * digits with no code anywhere near them, and marking every bank alert
     * sensitive would teach the user that the warning means nothing.
     */
    @Test
    fun `an amount is not a code`() {
        assertThat(holdsOneTimeCode("Rs 1500 debited from A/c XX1234 on 05-12-26.")).isFalse()
    }

    @Test
    fun `an empty body is not sensitive`() {
        assertThat(holdsOneTimeCode("")).isFalse()
    }
}
