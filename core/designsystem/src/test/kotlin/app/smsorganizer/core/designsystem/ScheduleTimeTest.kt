package app.smsorganizer.core.designsystem

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.Locale

/** The two halves of the picker and the way a scheduled time is shown (FR-M21, step 2.6b). */
class ScheduleTimeTest {
    private val india = ZoneId.of("Asia/Kolkata")
    private val newYork = ZoneId.of("America/New_York")

    private fun at(
        zone: ZoneId,
        local: LocalDateTime,
    ) = ZonedDateTime.of(local, zone).toInstant().toEpochMilli()

    private val utcMidnight15th = at(ZoneId.of("UTC"), LocalDateTime.of(2026, 12, 15, 0, 0))

    @Test
    fun `the picked day and clock are joined in the phone's zone`() {
        assertThat(
            fireAtFrom(utcMidnight15th, 9, 30, india),
        ).isEqualTo(at(india, LocalDateTime.of(2026, 12, 15, 9, 30)))
        assertThat(
            fireAtFrom(utcMidnight15th, 9, 30, newYork),
        ).isEqualTo(at(newYork, LocalDateTime.of(2026, 12, 15, 9, 30)))
    }

    @Test
    fun `the same day and clock in two zones are different instants`() {
        assertThat(fireAtFrom(utcMidnight15th, 9, 30, india)).isNotEqualTo(fireAtFrom(utcMidnight15th, 9, 30, newYork))
    }

    @Test
    fun `the picker starts on the day the instant falls on where the user is, not in UTC`() {
        // 23:30 on the 14th in India is still the 14th in UTC; 02:00 on the 15th in India is the 14th in UTC.
        val lateInIndia = at(india, LocalDateTime.of(2026, 12, 15, 2, 0))
        assertThat(utcMidnightOf(lateInIndia, india)).isEqualTo(utcMidnight15th)
        val lateInNewYork = at(newYork, LocalDateTime.of(2026, 12, 14, 22, 0))
        assertThat(utcMidnightOf(lateInNewYork, newYork)).isEqualTo(utcMidnight15th - 86_400_000L)
    }

    @Test
    fun `a day and clock survive the round trip through the picker`() {
        val start = at(newYork, LocalDateTime.of(2026, 12, 14, 22, 15))
        assertThat(fireAtFrom(utcMidnightOf(start, newYork), 22, 15, newYork)).isEqualTo(start)
    }

    private val now = at(india, LocalDateTime.of(2026, 12, 14, 9, 0))

    private fun show(fireAt: Long) = formatScheduledTime(fireAt, now, india, Locale.UK, tomorrow = "Tomorrow")

    @Test
    fun `today is the time alone`() {
        assertThat(show(at(india, LocalDateTime.of(2026, 12, 14, 18, 5)))).isEqualTo("18:05")
    }

    @Test
    fun `tomorrow says so`() {
        assertThat(show(at(india, LocalDateTime.of(2026, 12, 15, 8, 0)))).isEqualTo("Tomorrow, 08:00")
    }

    @Test
    fun `later this year is the weekday and date`() {
        assertThat(show(at(india, LocalDateTime.of(2026, 12, 25, 8, 0)))).isEqualTo("Fri 25 Dec, 08:00")
    }

    @Test
    fun `another year includes the year`() {
        assertThat(show(at(india, LocalDateTime.of(2027, 1, 2, 8, 0)))).isEqualTo("Sat 2 Jan 2027, 08:00")
    }

    @Test
    fun `the day boundary is the phone's local midnight, not UTC's`() {
        // 00:30 on the 15th in India is 19:00 UTC on the 14th: still tomorrow here.
        assertThat(show(at(india, LocalDateTime.of(2026, 12, 15, 0, 30)))).isEqualTo("Tomorrow, 00:30")
    }

    @Test
    fun `the word for tomorrow is the caller's`() {
        val text =
            formatScheduledTime(
                at(india, LocalDateTime.of(2026, 12, 15, 8, 0)),
                now,
                india,
                Locale.UK,
                tomorrow = "Kal",
            )
        assertThat(text).isEqualTo("Kal, 08:00")
    }

    @Test
    fun `today is today where the user is, not where the clock of the world is`() {
        // 23:00 UTC on the 14th is already 04:30 on the 15th in India: 10:00 on the 15th there is today, not tomorrow.
        val lateEvening = at(ZoneId.of("UTC"), LocalDateTime.of(2026, 12, 14, 23, 0))
        val text =
            formatScheduledTime(
                at(india, LocalDateTime.of(2026, 12, 15, 10, 0)),
                lateEvening,
                india,
                Locale.UK,
                tomorrow = "Tomorrow",
            )
        assertThat(text).isEqualTo("10:00")
    }
}
