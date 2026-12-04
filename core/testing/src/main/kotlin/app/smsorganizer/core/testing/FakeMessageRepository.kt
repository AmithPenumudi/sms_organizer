package app.smsorganizer.core.testing

import app.smsorganizer.core.domain.MessageRepository
import app.smsorganizer.core.model.Conversation
import app.smsorganizer.core.model.Message
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow

class FakeMessageRepository : MessageRepository {
    val conversations = MutableStateFlow<List<Conversation>>(emptyList())

    override fun observeConversations(): Flow<List<Conversation>> = conversations

    override fun observeMessages(threadId: Long): Flow<List<Message>> =
        throw UnsupportedOperationException("the inbox does not read a thread's messages")
}
