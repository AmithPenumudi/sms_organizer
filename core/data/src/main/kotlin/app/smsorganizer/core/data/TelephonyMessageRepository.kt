package app.smsorganizer.core.data

import android.content.ContentResolver
import android.database.ContentObserver
import android.net.Uri
import android.provider.Telephony
import app.smsorganizer.core.domain.MessageRepository
import app.smsorganizer.core.model.Conversation
import app.smsorganizer.core.model.Message
import app.smsorganizer.core.model.MessageBox
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map

/**
 * The only class that knows the Telephony provider's column names
 * (`02-architecture.md` §3.3).
 *
 * Reads go through a `ContentObserver` turned into a Flow, debounced, exactly as
 * `03-code-structure.md` §3.3 draws it: one incoming SMS can fire the observer
 * several times, and re-running the query for each of them is wasted work that
 * the UI sees as a flicker.
 */
class TelephonyMessageRepository(
    private val contentResolver: ContentResolver,
    private val io: CoroutineDispatcher,
) : MessageRepository {
    override fun observeConversations(): Flow<List<Conversation>> =
        observe(Telephony.MmsSms.CONTENT_URI) { readConversations() }

    override fun observeMessages(threadId: Long): Flow<List<Message>> =
        observe(Telephony.MmsSms.CONTENT_URI) { readMessages(threadId) }

    /**
     * Emits [read] once, then again whenever [uri] changes.
     *
     * The debounce covers the re-queries, not the first read: `debounce` waits
     * for quiet before emitting, so a trigger that arrives alone is emitted
     * after the window, and a burst collapses to one.
     */
    @OptIn(FlowPreview::class)
    private fun <T> observe(
        uri: Uri,
        read: () -> T,
    ): Flow<T> =
        callbackFlow {
            // No handler: with one, `onChange` is posted to that looper first, which
            // buys nothing here -- the callback only offers to a channel, which is
            // safe from the binder thread the provider notifies on, and the query
            // itself runs on `io` further down the chain. A main-thread hop per
            // notification would be pure overhead on the thread that draws.
            val observer =
                object : ContentObserver(null) {
                    override fun onChange(selfChange: Boolean) {
                        trySend(Unit)
                    }
                }
            contentResolver.registerContentObserver(uri, true, observer)
            trySend(Unit)
            awaitClose { contentResolver.unregisterContentObserver(observer) }
        }.debounce(REQUERY_DEBOUNCE_MS)
            .map { read() }
            .flowOn(io)

    private fun readConversations(): List<Conversation> =
        contentResolver
            .query(
                CONVERSATIONS_URI,
                CONVERSATION_COLUMNS,
                null,
                null,
                "${Telephony.ThreadsColumns.DATE} DESC",
            )?.use { cursor ->
                val threadId = cursor.getColumnIndexOrThrow(Telephony.ThreadsColumns._ID)
                val date = cursor.getColumnIndexOrThrow(Telephony.ThreadsColumns.DATE)
                val snippet = cursor.getColumnIndexOrThrow(Telephony.ThreadsColumns.SNIPPET)
                val count = cursor.getColumnIndexOrThrow(Telephony.ThreadsColumns.MESSAGE_COUNT)
                val read = cursor.getColumnIndexOrThrow(Telephony.ThreadsColumns.READ)
                val recipients = cursor.getColumnIndexOrThrow(Telephony.ThreadsColumns.RECIPIENT_IDS)
                buildList {
                    while (cursor.moveToNext()) {
                        add(
                            Conversation(
                                threadId = cursor.getLong(threadId),
                                timestamp = cursor.getLong(date),
                                snippet = cursor.getString(snippet).orEmpty(),
                                messageCount = cursor.getInt(count),
                                isRead = cursor.getInt(read) != 0,
                                recipientIds = cursor.getString(recipients).toRecipientIds(),
                            ),
                        )
                    }
                }
            }.orEmpty()

    private fun readMessages(threadId: Long): List<Message> =
        contentResolver
            .query(
                Telephony.Sms.CONTENT_URI,
                MESSAGE_COLUMNS,
                "${Telephony.Sms.THREAD_ID} = ?",
                arrayOf(threadId.toString()),
                "${Telephony.Sms.DATE} ASC",
            )?.use { cursor ->
                val id = cursor.getColumnIndexOrThrow(Telephony.Sms._ID)
                val thread = cursor.getColumnIndexOrThrow(Telephony.Sms.THREAD_ID)
                val address = cursor.getColumnIndexOrThrow(Telephony.Sms.ADDRESS)
                val body = cursor.getColumnIndexOrThrow(Telephony.Sms.BODY)
                val date = cursor.getColumnIndexOrThrow(Telephony.Sms.DATE)
                val type = cursor.getColumnIndexOrThrow(Telephony.Sms.TYPE)
                val read = cursor.getColumnIndexOrThrow(Telephony.Sms.READ)
                val subId = cursor.getColumnIndexOrThrow(Telephony.Sms.SUBSCRIPTION_ID)
                buildList {
                    while (cursor.moveToNext()) {
                        add(
                            Message(
                                id = cursor.getLong(id),
                                threadId = cursor.getLong(thread),
                                address = cursor.getString(address).orEmpty(),
                                body = cursor.getString(body).orEmpty(),
                                timestamp = cursor.getLong(date),
                                box = cursor.getInt(type).toMessageBox(),
                                isRead = cursor.getInt(read) != 0,
                                subscriptionId = cursor.getInt(subId),
                            ),
                        )
                    }
                }
            }.orEmpty()

    private companion object {
        /** `03-code-structure.md` §3.3: a single incoming SMS fires the observer several times. */
        const val REQUERY_DEBOUNCE_MS = 150L

        /** `simple=true` is what gives the snippet and message count in one query. */
        val CONVERSATIONS_URI: Uri =
            Telephony.MmsSms.CONTENT_CONVERSATIONS_URI
                .buildUpon()
                .appendQueryParameter("simple", "true")
                .build()

        val CONVERSATION_COLUMNS =
            arrayOf(
                Telephony.ThreadsColumns._ID,
                Telephony.ThreadsColumns.DATE,
                Telephony.ThreadsColumns.SNIPPET,
                Telephony.ThreadsColumns.MESSAGE_COUNT,
                Telephony.ThreadsColumns.READ,
                Telephony.ThreadsColumns.RECIPIENT_IDS,
            )

        val MESSAGE_COLUMNS =
            arrayOf(
                Telephony.Sms._ID,
                Telephony.Sms.THREAD_ID,
                Telephony.Sms.ADDRESS,
                Telephony.Sms.BODY,
                Telephony.Sms.DATE,
                Telephony.Sms.TYPE,
                Telephony.Sms.READ,
                Telephony.Sms.SUBSCRIPTION_ID,
            )

        /** `recipient_ids` is a space-separated list, even when it holds one id. */
        fun String?.toRecipientIds(): List<Long> = orEmpty().split(" ").mapNotNull { it.trim().toLongOrNull() }

        fun Int.toMessageBox(): MessageBox =
            when (this) {
                Telephony.Sms.MESSAGE_TYPE_INBOX -> MessageBox.INBOX
                Telephony.Sms.MESSAGE_TYPE_SENT -> MessageBox.SENT
                Telephony.Sms.MESSAGE_TYPE_DRAFT -> MessageBox.DRAFT
                Telephony.Sms.MESSAGE_TYPE_OUTBOX -> MessageBox.OUTBOX
                Telephony.Sms.MESSAGE_TYPE_FAILED -> MessageBox.FAILED
                Telephony.Sms.MESSAGE_TYPE_QUEUED -> MessageBox.QUEUED
                else -> MessageBox.UNKNOWN
            }
    }
}
