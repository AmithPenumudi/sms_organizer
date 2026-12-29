package app.smsorganizer.core.domain

import app.smsorganizer.core.classifier.Classifier
import app.smsorganizer.core.model.ConversationOrganisation
import app.smsorganizer.core.model.ImportedMessage
import app.smsorganizer.core.model.ImportedMms
import app.smsorganizer.core.model.ImportedPart
import app.smsorganizer.core.model.ImportedSms
import app.smsorganizer.core.model.Message
import app.smsorganizer.core.model.MessageBox
import app.smsorganizer.core.model.MmsAddress
import app.smsorganizer.core.testing.FakeBlockedSenderRepository
import app.smsorganizer.core.testing.FakeContactRepository
import app.smsorganizer.core.testing.FakeConversationMetaRepository
import app.smsorganizer.core.testing.FakeLabelRepository
import app.smsorganizer.core.testing.FakeMessageRepository
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import org.junit.jupiter.api.Test
import java.io.ByteArrayInputStream
import java.io.InputStream

/**
 * An import is content arriving (step 2.22, ADR-0050; TC-ARCH-05): a message **received** and **written** brings an
 * archived conversation back through the one rule every arrival uses; one the user sent, one already on the phone and
 * one from a blocked sender do not; once per thread; silently; and a store that cannot be written costs the un-archive
 * and nothing else.
 */
class ImportArrivalTest {
    private val repo = FakeMessageRepository()
    private val labels = FakeLabelRepository()
    private val meta = FakeConversationMetaRepository()
    private val blocked = FakeBlockedSenderRepository()
    private val failures = mutableListOf<String>()

    private val defaultApp =
        object : DefaultSmsAppRepository {
            override fun isDefaultSmsApp() = true

            override fun observeIsDefaultSmsApp(): Flow<Boolean> = flowOf(true)

            override fun isSmsRoleAvailable() = true
        }

    private fun import(vararg file: ImportedMessage): ImportResult.Done {
        val reader =
            object : BackupReader {
                override fun read(input: InputStream) =
                    object : BackupParse {
                        override val messages: Sequence<ImportedMessage> = file.asSequence()
                        override val report = ReadReport()
                    }
            }
        val importer =
            ImportMessages(
                defaultSmsApp = defaultApp,
                reader = reader,
                messages = repo,
                labels = labels,
                organised = meta,
                blockedSenders = blocked,
                newLabeller = {
                    MessageLabeller(FakeContactRepository(), Classifier()::classify, labels, { 0L }) { s, _ ->
                        failures += s
                    }
                },
                reportFailure = { stage, _ -> failures += stage },
            )
        var result: ImportResult? = null
        kotlinx.coroutines.test.runTest { result = importer({ ByteArrayInputStream(ByteArray(0)) }, {}) }
        return result as ImportResult.Done
    }

    /** The fake gives a thread to an address; the archived thread of a test is the one its sender lands in. */
    private fun archivedThreadOf(address: String): Long =
        (address.hashCode().toLong() and 0xFFFF).also {
            meta.organised.value =
                meta.organised.value + (it to ConversationOrganisation(archived = true, archivedAt = 1L))
        }

    private fun sms(
        address: String,
        box: MessageBox = MessageBox.INBOX,
        body: String = "hello from $address",
        date: Long = 5_000L,
    ) = ImportedSms(address, body, date, dateSent = null, box = box, isRead = true)

    private fun mms(
        address: String,
        box: Int = 1,
        messageId: String = "m-$address-$box",
    ) = ImportedMms(
        date = 9_000L,
        dateSent = null,
        box = box,
        messageId = messageId,
        contentType = "application/vnd.wap.multipart.related",
        messageType = if (box == 1) 132 else 128,
        isRead = true,
        isSeen = true,
        subscriptionId = -1,
        subject = null,
        addresses = listOf(MmsAddress(address, if (box == 1) 137 else 151, 106)),
        parts = listOf(ImportedPart(0, "text/plain", null, null, null, 106, "a caption", null, false)),
    )

    private fun archived(thread: Long) = meta.organised.value[thread]?.archived == true

    @Test
    fun `a received message brings its archived conversation back, and does so silently`() {
        val thread = archivedThreadOf(AMIT)

        val result = import(sms(AMIT))

        assertThat(result.imported).isEqualTo(1)
        assertThat(archived(thread)).isFalse()
        assertThat(meta.arrivals).containsExactly(thread)
        assertThat(meta.writes).isEmpty()
    }

    @Test
    fun `a message the user sent is their own activity and leaves the conversation archived`() {
        val thread = archivedThreadOf(AMIT)

        import(sms(AMIT, box = MessageBox.SENT))

        assertThat(archived(thread)).isTrue()
        assertThat(meta.arrivals).isEmpty()
    }

    @Test
    fun `a message already on the phone is not an arrival`() {
        val thread = archivedThreadOf(AMIT)
        repo.pageable += Message(1, thread, AMIT, "same", 5_000L, box = MessageBox.INBOX, isRead = true)

        val result = import(sms(AMIT, body = "same"))

        assertThat(result.duplicates).isEqualTo(1)
        assertThat(archived(thread)).isTrue()
        assertThat(meta.arrivals).isEmpty()
    }

    @Test
    fun `a blocked sender's message does not bring the conversation back, and another sender's does`() {
        val blockedThread = archivedThreadOf(SPAM)
        val otherThread = archivedThreadOf(AMIT)
        blocked.blockAddress("0$SPAM_DIGITS")

        import(sms(SPAM), sms(AMIT))

        assertThat(archived(blockedThread)).isTrue()
        assertThat(archived(otherThread)).isFalse()
        assertThat(meta.arrivals).containsExactly(otherThread)
    }

    @Test
    fun `a conversation is brought back once however many messages arrive in it`() {
        archivedThreadOf(AMIT)

        import(sms(AMIT, date = 1L), sms(AMIT, date = 2L), sms(AMIT, date = 3L))

        assertThat(meta.arrivals).hasSize(1)
    }

    @Test
    fun `a blocked message does not use up the thread's one arrival for an unblocked one after it`() {
        val thread = archivedThreadOf(AMIT)
        blocked.blockAddress("0$SPAM_DIGITS")

        import(mms(SPAM, messageId = "a"), mms(AMIT, messageId = "b"))

        assertThat(meta.arrivals).containsExactly(MMS_THREAD)
        assertThat(thread).isNotEqualTo(MMS_THREAD)
    }

    @Test
    fun `a received picture message brings its conversation back and a sent one does not`() {
        meta.organised.value = mapOf(MMS_THREAD to ConversationOrganisation(archived = true, archivedAt = 1L))

        import(mms(AMIT, box = 2))
        assertThat(archived(MMS_THREAD)).isTrue()

        import(mms(AMIT, box = 1))
        assertThat(archived(MMS_THREAD)).isFalse()
    }

    @Test
    fun `a store that cannot be written costs the un-archive and nothing else`() {
        val thread = archivedThreadOf(AMIT)
        meta.writeFailure = IllegalStateException("database is locked")

        val result = import(sms(AMIT), sms(AMIT, date = 6_000L))

        assertThat(result.imported).isEqualTo(2)
        assertThat(archived(thread)).isTrue()
        assertThat(failures).contains("unarchiveOnArrival")
    }

    @Test
    fun `a blocked-sender list that cannot be read fails open, as everywhere else`() {
        val thread = archivedThreadOf(AMIT)
        blocked.lookupFailure = IllegalStateException("cannot open")

        import(sms(AMIT))

        assertThat(archived(thread)).isFalse()
        assertThat(failures).isNotEmpty()
    }

    private companion object {
        const val AMIT = "+919876500001"
        const val SPAM_DIGITS = "9876500002"
        const val SPAM = "+91$SPAM_DIGITS"
        const val MMS_THREAD = 7L
    }
}
