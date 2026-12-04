package app.smsorganizer.core.testing

import app.smsorganizer.core.domain.MessageRepository
import app.smsorganizer.core.model.Conversation
import app.smsorganizer.core.model.Message
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow

class FakeMessageRepository : MessageRepository {
    val conversations = MutableStateFlow<List<Conversation>>(emptyList())

    /** One thread's messages. The id asked for is recorded in [requestedThreadIds]. */
    val messages = MutableStateFlow<List<Message>>(emptyList())

    val requestedThreadIds = mutableListOf<Long>()

    override fun observeConversations(): Flow<List<Conversation>> = conversations

    override fun observeMessages(threadId: Long): Flow<List<Message>> {
        requestedThreadIds += threadId
        return messages
    }
}
