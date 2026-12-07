package app.smsorganizer.core.designsystem

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.format.TextStyle
import java.util.Locale

/**
 * The time at the end of a row that stands for a message: a time today, a
 * weekday this week, a date before that, and a year when it was not this one.
 *
 * Here and not in a feature, since step 1.6a: the inbox and the search results
 * are two lists of the same thing, and a message shown as "Mon" in one and
 * "7 Dec" in the other is the same kind of mistake as a thread called two
 * different names. `core:designsystem` is the only module both may depend on
 * (docs/03 §1).
 *
 * [now] is a parameter rather than a call to the clock inside, so that the row
 * renders the same in a screenshot test as it does at 3 a.m. (docs/03 §4 asks
 * for injected time; the `Clock` interface in §3.1 arrives when something
 * outside the UI needs it.)
 */
fun formatConversationTimestamp(
    timestamp: Long,
    now: Long,
    zone: ZoneId = ZoneId.systemDefault(),
    locale: Locale = Locale.getDefault(),
): String {
    val sent = Instant.ofEpochMilli(timestamp).atZone(zone)
    val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
    return when {
        sent.toLocalDate() == today -> {
            DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).withLocale(locale).format(sent)
        }

        sent.toLocalDate() > today.minusDays(DAYS_SHOWN_AS_A_WEEKDAY) -> {
            sent.dayOfWeek.getDisplayName(TextStyle.SHORT, locale)
        }

        sent.year == today.year -> {
            DateTimeFormatter.ofPattern(DAY_AND_MONTH, locale).format(sent)
        }

        else -> {
            DateTimeFormatter.ofPattern(DAY_MONTH_AND_YEAR, locale).format(sent)
        }
    }
}

private const val DAYS_SHOWN_AS_A_WEEKDAY = 7L
private const val DAY_AND_MONTH = "d MMM"
private const val DAY_MONTH_AND_YEAR = "d MMM yyyy"
