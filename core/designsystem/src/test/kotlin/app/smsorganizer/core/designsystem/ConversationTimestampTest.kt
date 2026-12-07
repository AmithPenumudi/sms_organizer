package app.smsorganizer.core.designsystem

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.Locale

/**
 * What the time at the end of an inbox or search row says.
 *
 * A fixed zone and locale, because the point of these cases is the *choice* of
 * format -- time, weekday, date, date with year -- and a test that moved with
 * the machine's locale would assert nothing in CI.
 */
class ConversationTimestampTest {
    @Test
    fun `a message from today shows the time it arrived`() {
        assertThat(label(at = "2026-12-04T09:41:00")).isEqualTo("9:41 am")
    }

    @Test
    fun `a message from earlier this week shows the day`() {
        assertThat(label(at = "2026-12-01T09:41:00")).isEqualTo("Tue")
    }

    @Test
    fun `an older message shows the day and month`() {
        assertThat(label(at = "2026-10-12T09:41:00")).isEqualTo("12 Oct")
    }

    @Test
    fun `a message from another year shows the year`() {
        assertThat(label(at = "2025-10-12T09:41:00")).isEqualTo("12 Oct 2025")
    }

    /** Midnight is still today, however few minutes ago it was. */
    @Test
    fun `a message from just after midnight shows the time`() {
        assertThat(label(at = "2026-12-04T00:05:00", now = "2026-12-04T00:10:00")).isEqualTo("12:05 am")
    }

    /** Yesterday is a different day, even five minutes ago across midnight. */
    @Test
    fun `a message from just before midnight shows the day`() {
        assertThat(label(at = "2026-12-03T23:55:00", now = "2026-12-04T00:05:00")).isEqualTo("Thu")
    }

    private fun label(
        at: String,
        now: String = "2026-12-04T17:00:00",
    ) = formatConversationTimestamp(
        timestamp = epochMilli(at),
        now = epochMilli(now),
        zone = KOLKATA,
        locale = Locale.forLanguageTag("en-IN"),
    ).withPlainSpaces()

    /**
     * The locale data puts a narrow no-break space before "am", correctly, and
     * which space character that is moves with the ICU version the JVM or the
     * device ships. These cases are about the choice of format, not the spacing.
     */
    private fun String.withPlainSpaces() = map { if (it.isWhitespace()) ' ' else it }.joinToString("")

    private fun epochMilli(local: String) =
        ZonedDateTime.of(LocalDateTime.parse(local), KOLKATA).toInstant().toEpochMilli()

    private companion object {
        val KOLKATA: ZoneId = ZoneId.of("Asia/Kolkata")
    }
}
