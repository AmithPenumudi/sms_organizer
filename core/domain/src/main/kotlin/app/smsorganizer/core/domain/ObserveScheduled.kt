package app.smsorganizer.core.domain

import app.smsorganizer.core.model.ScheduledMessage
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map

/** One row of the Scheduled screen: the message and what to call who it is for. */
data class ScheduledEntry(
    val message: ScheduledMessage,
    val displayName: String,
)

/**
 * What the Scheduled screen shows: the messages, or **the fact that they could not be read**.
 *
 * A store that cannot be read must not look like an empty one: after a lost Keystore key the database *is* empty and
 * cannot
 * say why (docs/04 §4), and a failure to read it is a different thing the user should be told.
 */
data class ScheduledListing(
    val entries: List<ScheduledEntry> = emptyList(),
    val unreadable: Boolean = false,
)

/**
 * The Scheduled screen's list (FR-M21, step 2.6b): what the user can still act on, in the order it will fire, with each
 * recipient resolved to a name where the number is saved (`ContactNaming`, so one person is not called two things).
 *
 * `PENDING` rows can be edited and cancelled; `FAILED` and `MISSED` rows are listed so the user can see they did not go
 * (their actions are step 2.6c). **Cancelled and sent rows are not listed**: they are tombstones with no text left
 * (ADR-0024), and the only view of them is their disappearance.
 */
class ObserveScheduled(
    private val scheduled: ScheduledMessageRepository,
    private val contacts: ContactRepository,
    private val reportFailure: (String, Throwable) -> Unit,
) {
    operator fun invoke(): Flow<ScheduledListing> =
        scheduled
            .observeActionable()
            .map { rows -> ScheduledListing(rows.map { ScheduledEntry(it, contacts.nameFor(listOf(it.address))) }) }
            .catch { failure ->
                reportFailure("observeScheduled", failure)
                emit(ScheduledListing(unreadable = true))
            }
}
