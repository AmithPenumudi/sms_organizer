package app.smsorganizer.core.domain

import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

/** FR-B4, ADR-0026: twelve characters and entered twice, tested on both sides of each. */
class PassphrasePolicyTest {
    private fun check(
        first: String,
        second: String = first,
    ) = PassphrasePolicy.check(first.toCharArray(), second.toCharArray())

    @Test
    fun `twelve characters entered twice is accepted`() {
        assertThat(check("abcdefghijkl")).isNull()
    }

    @Test
    fun `eleven characters is too short, and so is nothing`() {
        assertThat(check("abcdefghijk")).isEqualTo(PassphraseProblem.TOO_SHORT)
        assertThat(check("")).isEqualTo(PassphraseProblem.TOO_SHORT)
    }

    @Test
    fun `two entries that differ are refused, by one character`() {
        assertThat(check("abcdefghijkl", "abcdefghijkm")).isEqualTo(PassphraseProblem.MISMATCH)
        assertThat(check("abcdefghijkl", "abcdefghijkl ")).isEqualTo(PassphraseProblem.MISMATCH)
    }

    @Test
    fun `too short is said before a mismatch`() {
        assertThat(check("short", "other")).isEqualTo(PassphraseProblem.TOO_SHORT)
    }

    @Test
    fun `length counts the characters a person sees, not UTF-16 units`() {
        // Six emoji are twelve UTF-16 units and six characters.
        assertThat(check("🎂🎂🎂🎂🎂🎂")).isEqualTo(PassphraseProblem.TOO_SHORT)
        assertThat(check("🎂🎂🎂🎂🎂🎂🎂🎂🎂🎂🎂🎂")).isNull()
    }

    @Test
    fun `spaces are characters and no composition is demanded`() {
        assertThat(check("            ")).isNull()
        assertThat(check("alllowercaseletters")).isNull()
    }
}
