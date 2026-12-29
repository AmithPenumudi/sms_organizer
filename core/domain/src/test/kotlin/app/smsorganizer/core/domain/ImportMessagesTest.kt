package app.smsorganizer.core.domain

import app.smsorganizer.core.classifier.Classifier
import app.smsorganizer.core.model.Classification
import app.smsorganizer.core.model.ExportableMms
import app.smsorganizer.core.model.ExportablePart
import app.smsorganizer.core.model.ImportedMessage
import app.smsorganizer.core.model.ImportedMms
import app.smsorganizer.core.model.ImportedPart
import app.smsorganizer.core.model.ImportedSms
import app.smsorganizer.core.model.Message
import app.smsorganizer.core.model.MessageBox
import app.smsorganizer.core.model.MmsAddress
import app.smsorganizer.core.model.SmsInput
import app.smsorganizer.core.model.ref
import app.smsorganizer.core.testing.FakeBlockedSenderRepository
import app.smsorganizer.core.testing.FakeContactRepository
import app.smsorganizer.core.testing.FakeConversationMetaRepository
import app.smsorganizer.core.testing.FakeLabelRepository
import app.smsorganizer.core.testing.FakeMessageRepository
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import java.io.ByteArrayInputStream
import java.io.InputStream

/**
 * Import (FR-B2, step 2.7b, ADR-0025; TC-BAK-01, 02, 03, 05, 06): the role gate, **pass 1 writes nothing**, the key
 * decides what is already there, what is written is labelled and never announced, and **an interrupted import is
 * finished
 * by running it again**.
 */
class ImportMessagesTest {
    private val repo = FakeMessageRepository()
    private val labels = FakeLabelRepository()
    private val failures = mutableListOf<String>()
    private var isDefault = true
    private var classify: (SmsInput) -> Classification = Classifier()::classify

    private val defaultApp =
        object : DefaultSmsAppRepository {
            override fun isDefaultSmsApp() = isDefault

            override fun observeIsDefaultSmsApp(): Flow<Boolean> = flowOf(isDefault)

            override fun isSmsRoleAvailable() = true
        }

    /** A reader over a list, with the failures a real file can have: at the start, or only after some good messages. */
    private class FakeReader(
        val messages: List<ImportedMessage>,
        val unsupported: Int = 0,
        val failAt: Int? = null,
        val failAtOpen: Boolean = false,
        val cancelAt: Int? = null,
    ) : BackupReader {
        var reads = 0

        override fun read(input: InputStream): BackupParse {
            reads++
            if (failAtOpen) throw BackupFormatException("the file is not well-formed XML (near line 1)")
            return object : BackupParse {
                override val messages: Sequence<ImportedMessage> =
                    sequence {
                        this@FakeReader.messages.forEachIndexed { i, sms ->
                            if (failAt == i) throw BackupFormatException("a message on line ${i + 2} has no \"date\"")
                            if (cancelAt == i) throw CancellationException("the user left")
                            yield(sms)
                        }
                    }
                override val report = ReadReport(unsupported)
            }
        }
    }

    private class Source : BackupSource {
        var opened = 0

        override fun open(): InputStream {
            opened++
            return ByteArrayInputStream(ByteArray(0))
        }
    }

    private fun importer(reader: BackupReader) =
        ImportMessages(
            defaultSmsApp = defaultApp,
            reader = reader,
            messages = repo,
            labels = labels,
            organised = FakeConversationMetaRepository(),
            blockedSenders = FakeBlockedSenderRepository(),
            newLabeller = {
                MessageLabeller(FakeContactRepository(), classify, labels, { NOW }) { stage, _ ->
                    failures +=
                        stage
                }
            },
            reportFailure = { stage, _ -> failures += stage },
        )

    private fun sms(
        i: Int,
        address: String = "+919876500000",
        box: MessageBox = MessageBox.INBOX,
        body: String = "message number $i",
        date: Long = 1_000L + i,
    ) = ImportedSms(address, body, date, dateSent = null, box = box, isRead = true)

    private fun existing(
        id: Long,
        address: String,
        body: String,
        date: Long,
        box: MessageBox = MessageBox.INBOX,
    ) = Message(id, 1, address, body, date, box = box, isRead = true).also { repo.pageable += it }

    private suspend fun run(
        reader: FakeReader,
        source: Source = Source(),
        progress: (ImportProgress) -> Unit = {},
    ) = importer(reader)(source, progress)

    // ---- the gate ----

    @Test
    fun `without the role it does nothing and does not even open the file`() =
        runTest {
            isDefault = false
            val source = Source()
            val reader = FakeReader(listOf(sms(1)))

            val result = run(reader, source)

            assertThat(result).isEqualTo(ImportResult.NotDefaultApp)
            assertThat(source.opened).isEqualTo(0)
            assertThat(reader.reads).isEqualTo(0)
            assertThat(repo.importBatches).isEmpty()
        }

    // ---- TC-BAK-06: a file that is not a backup writes nothing ----

    @Test
    fun `a file that cannot be opened as a backup is refused with the provider untouched`() =
        runTest {
            val result = run(FakeReader(listOf(sms(1)), failAtOpen = true))

            assertThat(result).isEqualTo(ImportResult.Unreadable("the file is not well-formed XML (near line 1)"))
            assertThat(repo.importBatches).isEmpty()
            assertThat(labels.saved).isEmpty()
            assertThat(failures).containsExactly("importUnreadable")
        }

    @Test
    fun `a file that goes bad three hundred messages in writes none of them`() =
        runTest {
            val messages = (1..500).map { sms(it) }

            val result = run(FakeReader(messages, failAt = 300))

            assertThat(result).isInstanceOf(ImportResult.Unreadable::class.java)
            assertThat(repo.importBatches).isEmpty()
            assertThat(repo.pageable).isEmpty()
        }

    @Test
    fun `the reason shown never quotes the file`() =
        runTest {
            val secret = "+919876543210 and the text of a message"
            val result = run(FakeReader(listOf(sms(1, address = secret)), failAt = 0)) as ImportResult.Unreadable

            assertThat(result.reason).doesNotContain("919876543210")
            assertThat(result.reason).doesNotContain("text of a message")
        }

    // ---- TC-BAK-01: it writes everything, as it was ----

    @Test
    fun `every message of a new file is written, in order, with its own date box and read state`() =
        runTest {
            val file =
                listOf(
                    ImportedSms(
                        "+919876500000",
                        "in",
                        5_000,
                        4_000,
                        MessageBox.INBOX,
                        isRead = false,
                        subscriptionId = 3,
                    ),
                    ImportedSms("+919876500000", "out", 6_000, null, MessageBox.SENT, isRead = true),
                    ImportedSms("+919876500001", "draft", 7_000, null, MessageBox.DRAFT, isRead = true),
                )

            val result = run(FakeReader(file)) as ImportResult.Done

            assertThat(result.imported).isEqualTo(3)
            assertThat(result.duplicates).isEqualTo(0)
            assertThat(repo.importBatches.flatten()).isEqualTo(file)
        }

    @Test
    fun `messages are written a hundred at a time`() =
        runTest {
            run(FakeReader((1..250).map { sms(it) }))

            assertThat(repo.importBatches.map { it.size }).containsExactly(100, 100, 50).inOrder()
        }

    @Test
    fun `an empty file is a valid import of nothing`() =
        runTest {
            val result = run(FakeReader(emptyList()))

            assertThat(result).isEqualTo(ImportResult.Done(0, 0, 0, 0, 0))
            assertThat(repo.importBatches).isEmpty()
        }

    @Test
    fun `messages in a box this version does not know are counted and not written`() =
        runTest {
            val result = run(FakeReader(listOf(sms(1)), unsupported = 2)) as ImportResult.Done

            assertThat(result.unsupported).isEqualTo(2)
            assertThat(result.imported).isEqualTo(1)
        }

    // ---- TC-BAK-02: the same file twice adds nothing ----

    @Test
    fun `importing the same file again adds nothing`() =
        runTest {
            val file = (1..250).map { sms(it) }

            val first = run(FakeReader(file)) as ImportResult.Done
            val second = run(FakeReader(file)) as ImportResult.Done

            assertThat(first.imported).isEqualTo(250)
            assertThat(second.imported).isEqualTo(0)
            assertThat(second.duplicates).isEqualTo(250)
            assertThat(repo.pageable).hasSize(250)
        }

    @Test
    fun `a message repeated within the file is one message`() =
        runTest {
            val result = run(FakeReader(listOf(sms(1), sms(2), sms(1), sms(1)))) as ImportResult.Done

            assertThat(result.imported).isEqualTo(2)
            assertThat(result.duplicates).isEqualTo(2)
        }

    @Test
    fun `a message already in the phone is not written again, however its number is written`() =
        runTest {
            existing(1, "09876500000", "hello", 5_000)

            val result =
                run(
                    FakeReader(listOf(ImportedSms("+919876500000", "hello", 5_000, null, MessageBox.INBOX, true))),
                ) as ImportResult.Done

            assertThat(result.duplicates).isEqualTo(1)
            assertThat(result.imported).isEqualTo(0)
        }

    @Test
    fun `a brand sender is matched as written and another brand is not matched`() =
        runTest {
            existing(1, "VM-HDFCBK", "Your OTP is 123456", 5_000)
            val file =
                listOf(
                    ImportedSms("vm-hdfcbk", "Your OTP is 123456", 5_000, null, MessageBox.INBOX, true),
                    ImportedSms("AX-HDFCBK", "Your OTP is 123456", 5_000, null, MessageBox.INBOX, true),
                )

            val result = run(FakeReader(file)) as ImportResult.Done

            assertThat(result.duplicates).isEqualTo(1)
            assertThat(result.imported).isEqualTo(1)
            assertThat(
                repo.importBatches
                    .single()
                    .single()
                    .address,
            ).isEqualTo("AX-HDFCBK")
        }

    @Test
    fun `a short code is matched as the exact string`() =
        runTest {
            existing(1, "56161", "offer", 5_000)
            val file =
                listOf(
                    ImportedSms("56161", "offer", 5_000, null, MessageBox.INBOX, true),
                    ImportedSms("056161", "offer", 5_000, null, MessageBox.INBOX, true),
                )

            val result = run(FakeReader(file)) as ImportResult.Done

            assertThat(result.duplicates).isEqualTo(1)
            assertThat(
                repo.importBatches
                    .single()
                    .single()
                    .address,
            ).isEqualTo("056161")
        }

    @Test
    fun `the same text sent and received are both kept`() =
        runTest {
            existing(1, "+919876500000", "ok", 5_000, MessageBox.INBOX)

            val result =
                run(
                    FakeReader(listOf(sms(1, body = "ok", date = 5_000, box = MessageBox.SENT))),
                ) as ImportResult.Done

            assertThat(result.imported).isEqualTo(1)
        }

    @Test
    fun `a message a millisecond off is a different message`() =
        runTest {
            existing(1, "+919876500000", "ok", 5_000)

            val result = run(FakeReader(listOf(sms(1, body = "ok", date = 5_001)))) as ImportResult.Done

            assertThat(result.imported).isEqualTo(1)
        }

    // ---- what it does about labels: the load-bearing part ----

    @Test
    fun `a received message it writes is labelled, and a sent one is not`() =
        runTest {
            val file =
                listOf(
                    sms(1, body = "Your OTP is 482913. Do not share."),
                    sms(2, box = MessageBox.SENT),
                    sms(3, box = MessageBox.DRAFT),
                )

            val result = run(FakeReader(file)) as ImportResult.Done

            assertThat(result.labelled).isEqualTo(1)
            assertThat(labels.saved).hasSize(1)
            assertThat(
                labels.saved
                    .single()
                    .classification.otp,
            ).isEqualTo("482913")
            assertThat(
                labels.saved.single().message,
            ).isEqualTo(repo.pageable.first { it.body.startsWith("Your OTP") }.ref)
        }

    @Test
    fun `every received message written gets a label`() =
        runTest {
            run(FakeReader((1..250).map { sms(it) }))

            assertThat(labels.saved).hasSize(250)
        }

    @Test
    fun `a message already there with no label is labelled, and one that has a label is left alone`() =
        runTest {
            val unlabelled = existing(1, "+919876500000", "message number 1", 1_001)
            val labelled = existing(2, "+919876500000", "message number 2", 1_002)
            labels.saveAll(
                listOf(
                    MessageLabeller(FakeContactRepository(), classify, labels, { 77 }) { _, _ -> }.labelOf(labelled)!!,
                ),
            )
            val before = labels.saved.single { it.message == labelled.ref }

            val result = run(FakeReader(listOf(sms(1), sms(2)))) as ImportResult.Done

            assertThat(result.imported).isEqualTo(0)
            assertThat(result.labelled).isEqualTo(1)
            assertThat(labels.saved.map { it.message }).containsExactly(unlabelled.ref, labelled.ref)
            assertThat(labels.saved.single { it.message == labelled.ref }).isEqualTo(before)
        }

    @Test
    fun `a received message that is on the phone but not in the file is not labelled`() =
        runTest {
            existing(1, "+919876500000", "message number 1", 1_001)
            val other = existing(2, "+919876500000", "not in the file", 1_002)

            val result = run(FakeReader(listOf(sms(1)))) as ImportResult.Done

            assertThat(result.labelled).isEqualTo(1)
            assertThat(labels.saved.map { it.message }).doesNotContain(other.ref)
        }

    @Test
    fun `a provider with more than one page of messages is read to its end`() =
        runTest {
            (1..1_200).forEach { existing(it.toLong(), "+919876500000", "message number $it", 1_000L + it) }

            val result = run(FakeReader((1..1_200).map { sms(it) } + sms(1_201))) as ImportResult.Done

            assertThat(result.imported).isEqualTo(1)
            assertThat(result.duplicates).isEqualTo(1_200)
        }

    @Test
    fun `a message the classifier cannot read is still imported, without a label, and reported`() =
        runTest {
            classify = { error("classifier broke") }

            val result = run(FakeReader(listOf(sms(1)))) as ImportResult.Done

            assertThat(result.imported).isEqualTo(1)
            assertThat(result.labelled).isEqualTo(0)
            assertThat(failures).contains("classify")
        }

    // ---- recovery ----

    @Test
    fun `a provider that stops part way reports how many were written, and running it again finishes it`() =
        runTest {
            val file = (1..250).map { sms(it) }
            repo.importFailureAfterCalls = 1

            val first = run(FakeReader(file))

            assertThat(first).isEqualTo(ImportResult.Failed(imported = 100))
            assertThat(repo.pageable).hasSize(100)
            assertThat(failures).contains("importMessages")

            repo.importFailureAfterCalls = null
            val second = run(FakeReader(file)) as ImportResult.Done

            assertThat(second.imported).isEqualTo(150)
            assertThat(second.duplicates).isEqualTo(100)
            assertThat(repo.pageable).hasSize(250)
            assertThat(repo.pageable.map { it.body }.toSet()).hasSize(250)
            assertThat(labels.saved).hasSize(250)
        }

    @Test
    fun `a provider that cannot be read at all fails before anything is written`() =
        runTest {
            repo.countFailure = SecurityException("no permission")

            val result = run(FakeReader(listOf(sms(1))))

            assertThat(result).isEqualTo(ImportResult.Failed(0))
            assertThat(repo.importBatches).isEmpty()
        }

    @Test
    fun `a cancelled import stays cancelled and is not reported as a failure`() =
        runTest {
            val thrown = runCatching { run(FakeReader((1..10).map { sms(it) }, cancelAt = 5)) }.exceptionOrNull()

            assertThat(thrown).isInstanceOf(CancellationException::class.java)
            assertThat(failures).isEmpty()
        }

    // ---- reading ----

    @Test
    fun `the file is read twice, once to check it and once to write it`() =
        runTest {
            val reader = FakeReader(listOf(sms(1)))
            val source = Source()

            run(reader, source)

            assertThat(reader.reads).isEqualTo(2)
            assertThat(source.opened).isEqualTo(2)
        }

    @Test
    fun `progress says it is checking the file, then the phone, then writing, and ends at the total`() =
        runTest {
            existing(1, "+919876500001", "other", 9)
            val seen = mutableListOf<ImportProgress>()

            run(FakeReader((1..120).map { sms(it) }), progress = { seen += it })

            assertThat(seen.first()).isEqualTo(ImportProgress.Validating)
            assertThat(seen).contains(ImportProgress.Checking(0, 1))
            assertThat(seen).contains(ImportProgress.Checking(1, 1))
            assertThat(seen.last()).isEqualTo(ImportProgress.Importing(120, 120))
            assertThat(
                seen.indexOfFirst {
                    it is ImportProgress.Checking
                },
            ).isLessThan(seen.indexOfFirst { it is ImportProgress.Importing })
        }

    private companion object {
        const val NOW = 1_797_238_800_000L
    }

    // ---- picture and group messages (step 2.7d, ADR-0028) ----

    @Suppress("LongParameterList")
    private fun part(
        sequence: Int,
        type: String,
        text: String? = null,
        name: String? = null,
        data: ByteArray? = null,
        omitted: Boolean = false,
    ) = ImportedPart(sequence, type, name, null, null, 106, text, data, omitted)

    @Suppress("LongParameterList")
    private fun picture(
        messageId: String? = "m-1",
        date: Long = 1_700_000_000_000L,
        box: Int = 1,
        text: String = "a caption",
        addresses: List<String> = listOf("+919876500000"),
        attachments: List<ImportedPart> = listOf(part(1, "image/jpeg", name = "p.jpg", data = ByteArray(4))),
    ) = ImportedMms(
        date = date,
        dateSent = null,
        box = box,
        messageId = messageId,
        contentType = "application/vnd.wap.multipart.related",
        messageType = if (box == 1) 132 else 128,
        isRead = true,
        isSeen = true,
        subscriptionId = -1,
        subject = null,
        addresses = addresses.mapIndexed { i, a -> MmsAddress(a, if (i == 0 && box == 1) 137 else 151, 106) },
        parts = listOf(part(0, "text/plain", text = text)) + attachments,
    )

    private fun onPhone(mms: ImportedMms) {
        repo.exportableMms +=
            ExportableMms(
                id = repo.exportableMms.size + 1L,
                date = mms.date,
                dateSent = null,
                box = mms.box,
                messageId = mms.messageId,
                contentType = mms.contentType,
                messageType = mms.messageType,
                isRead = true,
                isSeen = true,
                subscriptionId = -1,
                subject = null,
                addresses = mms.addresses,
                parts =
                    mms.parts.mapIndexed { i, p ->
                        ExportablePart(i.toLong(), p.sequence, p.contentType, p.name, null, null, 106, p.text)
                    },
            )
    }

    @Test
    fun `a picture message is written whole, counted, and labelled when it was received`() =
        runTest {
            val result = run(FakeReader(listOf(sms(1), picture()))) as ImportResult.Done

            assertThat(repo.importedMms).hasSize(1)
            assertThat(result.imported).isEqualTo(2)
            assertThat(result.mmsImported).isEqualTo(1)
            assertThat(result.labelled).isEqualTo(2)
        }

    @Test
    fun `a sent picture message is written and not labelled`() =
        runTest {
            val result = run(FakeReader(listOf(picture(box = 2)))) as ImportResult.Done

            assertThat(result.mmsImported).isEqualTo(1)
            assertThat(result.labelled).isEqualTo(0)
        }

    @Test
    fun `a picture message with the carrier's id that is on the phone is not written again`() =
        runTest {
            onPhone(picture(messageId = "m-7"))

            val result =
                run(
                    FakeReader(listOf(picture(messageId = "m-7", text = "different text"))),
                ) as ImportResult.Done

            assertThat(repo.importedMms).isEmpty()
            assertThat(result.duplicates).isEqualTo(1)
        }

    @Test
    fun `another carrier id is another message, even with the same words`() =
        runTest {
            onPhone(picture(messageId = "m-7"))

            val result = run(FakeReader(listOf(picture(messageId = "m-8")))) as ImportResult.Done

            assertThat(result.mmsImported).isEqualTo(1)
        }

    @Test
    fun `with no carrier id the date to the second, people, box, words and attachments decide`() =
        runTest {
            onPhone(picture(messageId = null))

            val same = picture(messageId = null, date = 1_700_000_000_900L)
            val nextSecond = picture(messageId = null, date = 1_700_000_001_000L)
            val otherPerson = picture(messageId = null, addresses = listOf("+919876500009"))
            val otherBox = picture(messageId = null, box = 2)
            val otherWords = picture(messageId = null, text = "other words")
            val otherFile =
                picture(
                    messageId = null,
                    attachments = listOf(part(1, "image/jpeg", name = "q.jpg", data = ByteArray(4))),
                )
            val otherType =
                picture(
                    messageId = null,
                    attachments = listOf(part(1, "image/png", name = "p.jpg", data = ByteArray(4))),
                )

            val result =
                run(
                    FakeReader(listOf(same, nextSecond, otherPerson, otherBox, otherWords, otherFile, otherType)),
                ) as ImportResult.Done

            // Only the first, a millisecond inside the same second, is the message that is already there.
            assertThat(result.duplicates).isEqualTo(1)
            assertThat(result.mmsImported).isEqualTo(6)
        }

    @Test
    fun `the same picture message twice in a file is one`() =
        runTest {
            val result = run(FakeReader(listOf(picture(), picture()))) as ImportResult.Done

            assertThat(result.mmsImported).isEqualTo(1)
            assertThat(result.duplicates).isEqualTo(1)
        }

    @Test
    fun `a picture message does not match a text with the same words`() =
        runTest {
            repo.pageable +=
                Message(1, 1, "+919876500000", "a caption", 1_700_000_000_000L, box = MessageBox.INBOX, isRead = true)

            val result = run(FakeReader(listOf(picture(messageId = null)))) as ImportResult.Done

            assertThat(result.mmsImported).isEqualTo(1)
        }

    @Test
    fun `the phone's picture messages are read in pages, all of them`() =
        runTest {
            (1..450).forEach { onPhone(picture(messageId = "m-$it")) }

            val result =
                run(
                    FakeReader(
                        listOf(picture(messageId = "m-1"), picture(messageId = "m-450"), picture(messageId = "m-451")),
                    ),
                ) as ImportResult.Done

            assertThat(result.duplicates).isEqualTo(2)
            assertThat(result.mmsImported).isEqualTo(1)
        }

    @Test
    fun `attachments the backup left out are counted, and the message is still written`() =
        runTest {
            val left =
                picture(
                    attachments =
                        listOf(
                            part(1, "video/mp4", name = "v.mp4", omitted = true),
                            part(2, "image/jpeg", data = ByteArray(2)),
                        ),
                )

            val result = run(FakeReader(listOf(left))) as ImportResult.Done

            assertThat(result.partsOmitted).isEqualTo(1)
            assertThat(result.mmsImported).isEqualTo(1)
        }

    @Test
    fun `a file bad after a picture message writes nothing at all`() =
        runTest {
            val result = run(FakeReader(listOf(picture(), sms(1), sms(2)), failAt = 2))

            assertThat(result).isInstanceOf(ImportResult.Unreadable::class.java)
            assertThat(repo.importedMms).isEmpty()
            assertThat(repo.importBatches).isEmpty()
        }

    @Test
    fun `a provider that stops answering part way through the pictures is finished by running it again`() =
        runTest {
            val file = (1..5).map { picture(messageId = "m-$it") }
            repo.importMmsFailureAfterCalls = 2

            val first = run(FakeReader(file))
            repo.importMmsFailureAfterCalls = null
            val second = run(FakeReader(file)) as ImportResult.Done

            assertThat(first).isEqualTo(ImportResult.Failed(2))
            assertThat(second.mmsImported).isEqualTo(3)
            assertThat(second.duplicates).isEqualTo(2)
            assertThat(repo.importedMms.map { it.messageId }).containsExactly("m-1", "m-2", "m-3", "m-4", "m-5")
        }

    @Test
    fun `progress counts picture messages in the total`() =
        runTest {
            onPhone(picture(messageId = "on-phone"))
            val seen = mutableListOf<ImportProgress>()

            run(FakeReader(listOf(sms(1), picture())), progress = { seen += it })

            assertThat(seen).contains(ImportProgress.Importing(2, 2))
            assertThat(seen.filterIsInstance<ImportProgress.Checking>().last().total).isEqualTo(1)
        }

    @Test
    fun `a picture message the provider refuses stops the import with what was written so far`() =
        runTest {
            repo.importMmsRefused = true

            val result = run(FakeReader(listOf(picture())))

            assertThat(result).isEqualTo(ImportResult.Failed(0))
            assertThat(failures).contains("importMessages")
        }
}
