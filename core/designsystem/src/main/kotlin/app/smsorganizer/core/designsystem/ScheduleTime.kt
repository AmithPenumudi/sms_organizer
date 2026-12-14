package app.smsorganizer.core.designsystem

import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

/**
 * The instant a date picker's day and a time picker's hour and minute stand for (FR-M21, step 2.6b).
 *
 * `DatePicker` answers in **UTC midnight of the chosen day**, whatever the phone's zone; the hour and minute are the
 * user's wall clock. Joined in the phone's zone, so "9:00 on the 15th" is 9:00 where the user is -- and the instant
 * is absolute, which is how the alarm is armed (ADR-0024).
 */
fun fireAtFrom(
    dateUtcMillis: Long,
    hour: Int,
    minute: Int,
    zone: ZoneId = ZoneId.systemDefault(),
): Long {
    val day = Instant.ofEpochMilli(dateUtcMillis).atZone(ZoneOffset.UTC).toLocalDate()
    return LocalDateTime
        .of(day, LocalTime.of(hour, minute))
        .atZone(zone)
        .toInstant()
        .toEpochMilli()
}

/** The picker's starting day, as `DatePicker` wants it: UTC midnight of the day [instant] falls on in [zone]. */
fun utcMidnightOf(
    instant: Long,
    zone: ZoneId = ZoneId.systemDefault(),
): Long =
    Instant
        .ofEpochMilli(instant)
        .atZone(zone)
        .toLocalDate()
        .atStartOfDay(ZoneOffset.UTC)
        .toInstant()
        .toEpochMilli()

/**
 * A scheduled time for a row or a confirmation: the time alone for today, **"Tomorrow"** and the time for tomorrow,
 * and the
 * weekday, date and time after that, with the year when it is not this one. Unlike a conversation's timestamp it is
 * about the *future*, so it never says "Mon" for a day a week away without a date.
 */
fun formatScheduledTime(
    fireAt: Long,
    now: Long,
    zone: ZoneId = ZoneId.systemDefault(),
    locale: Locale = Locale.getDefault(),
    tomorrow: String = "Tomorrow",
): String {
    val at = Instant.ofEpochMilli(fireAt).atZone(zone)
    val today: LocalDate = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
    val time = DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).withLocale(locale).format(at)
    val day = at.toLocalDate()
    return when {
        day == today -> {
            time
        }

        day == today.plusDays(1) -> {
            "$tomorrow, $time"
        }

        day.year == today.year -> {
            "${DateTimeFormatter.ofPattern("EEE d MMM", locale).format(at)}, $time"
        }

        else -> {
            "${DateTimeFormatter.ofPattern("EEE d MMM yyyy", locale).format(at)}, $time"
        }
    }
}
