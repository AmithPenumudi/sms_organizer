package app.smsorganizer.feature.conversation

import app.smsorganizer.core.model.Message
import app.smsorganizer.core.model.MessageBox
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

/** A row of the conversation: a day heading, or a message. */
internal sealed interface ConversationItem {
    /** The date itself, not a label: the screen holds the words (docs/03 §4). */
    data class Day(
        val date: LocalDate,
    ) : ConversationItem

    data class Bubble(
        val message: Message,
    ) : ConversationItem
}

/**
 * Messages, oldest first, with a day heading before the first message of each
 * day.
 *
 * A pure function of the list and the time zone, so the grouping can be tested
 * without a screen -- which matters because the interesting cases are two
 * messages either side of midnight, not two messages in a list.
 */
internal fun conversationItems(
    messages: List<Message>,
    zone: ZoneId = ZoneId.systemDefault(),
): List<ConversationItem> =
    buildList {
        var lastDay: LocalDate? = null
        messages.forEach { message ->
            val day = Instant.ofEpochMilli(message.timestamp).atZone(zone).toLocalDate()
            if (day != lastDay) {
                add(ConversationItem.Day(day))
                lastDay = day
            }
            add(ConversationItem.Bubble(message))
        }
    }

/** The time inside a bubble. The day is already in the heading above it. */
internal fun bubbleTime(
    timestamp: Long,
    zone: ZoneId = ZoneId.systemDefault(),
    locale: Locale = Locale.getDefault(),
): String =
    DateTimeFormatter
        .ofLocalizedTime(FormatStyle.SHORT)
        .withLocale(locale)
        .format(Instant.ofEpochMilli(timestamp).atZone(zone))

/**
 * The date in a day heading, for a day that is neither today nor yesterday.
 *
 * Medium rather than short, so that November is a word: "28/11/26" is read in a
 * different order in different countries, and a thread is one of the places a
 * reader scans for a date without stopping to work out the format.
 */
internal fun dayDate(
    date: LocalDate,
    locale: Locale = Locale.getDefault(),
): String =
    DateTimeFormatter
        .ofLocalizedDate(FormatStyle.MEDIUM)
        .withLocale(locale)
        .format(date)

/**
 * What a bubble says about a message that has not been downloaded
 * (step 1.5d-ii), or null for a message whose bytes are here.
 *
 * Three states and no fourth. There is deliberately no "downloading": the
 * platform reports the *outcome* of a fetch and never its progress, so a
 * spinner would be this app guessing (`MmsWaiting`). What the user gets instead
 * is a row that stops saying "failed" the moment the platform has been asked
 * again, which is a fact rather than an animation.
 *
 * Public, unlike the rest of this file, because [MessageBubble] takes one and is
 * public itself.
 */
enum class WaitingState {
    /** Announced, not fetched, and worth asking for. */
    ASK,

    /** The last attempt was refused, and the row says so. */
    FAILED,

    /** Past the carrier's own `exp`: there is nothing left to fetch. */
    EXPIRED,

    /** This device has no way to fetch it (step 2.33). */
    UNSUPPORTED,
}

/**
 * A pure function of the row and the clock, so the one interesting case -- a
 * message that expires while the thread is open -- is a test and not a wait.
 *
 * [WaitingState.EXPIRED] wins over [WaitingState.FAILED], because a message the
 * carrier has dropped cannot be fetched whatever the last attempt did, and a
 * button that cannot work is worse than no button.
 */
internal fun Message.waitingState(
    now: Long,
    canFetch: Boolean = true,
): WaitingState? =
    waiting?.let { waiting ->
        val expiresAt = waiting.expiresAt
        when {
            expiresAt != null && expiresAt < now -> WaitingState.EXPIRED
            !canFetch -> WaitingState.UNSUPPORTED
            waiting.failed -> WaitingState.FAILED
            else -> WaitingState.ASK
        }
    }

/**
 * Which side a bubble sits on. Anything this phone produced is "ours", including
 * a message that never made it out: a failed send is still something the user
 * wrote, and showing it on the other side would read as a message *from* the
 * other person.
 */
internal val Message.isOutgoing: Boolean
    get() = box != MessageBox.INBOX && box != MessageBox.UNKNOWN
