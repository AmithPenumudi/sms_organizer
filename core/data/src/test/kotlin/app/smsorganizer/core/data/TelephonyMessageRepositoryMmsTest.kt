package app.smsorganizer.core.data

import android.content.Context
import android.provider.Telephony
import androidx.test.core.app.ApplicationProvider
import app.cash.turbine.test
import app.smsorganizer.core.model.Message
import app.smsorganizer.core.model.MessageBox
import app.smsorganizer.core.model.MessageKind
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowContentResolver

/**
 * Reading MMS (step 1.5a), and **TC-READ-05** -- the case 1.2a could not run
 * because there was no MMS row to sort against an SMS one.
 *
 * An MMS is three tables, not one (docs/04 §2), and every interesting thing here
 * is a join or a unit conversion the provider will not do: the body is in the
 * part table, the sender is in a third table, and `date` is in **seconds** while
 * `content://sms.date` is in milliseconds. So these go through a real
 * `ContentResolver` and real cursors, with [FakeTelephonyProvider] standing in
 * for the provider itself. Every address and body is synthetic (CLAUDE.md).
 */
@RunWith(RobolectricTestRunner::class)
class TelephonyMessageRepositoryMmsTest {
    private lateinit var provider: FakeTelephonyProvider
    private var nextId = 1L

    @Before
    fun seedTheProvider() {
        provider = FakeTelephonyProvider()
        ShadowContentResolver.registerProviderInternal(Telephony.MmsSms.CONTENT_URI.authority, provider)
        ShadowContentResolver.registerProviderInternal(Telephony.Sms.CONTENT_URI.authority, provider)
        // The third authority, new in 1.5a: `content://mms` and the part and addr
        // tables under it.
        ShadowContentResolver.registerProviderInternal(Telephony.Mms.CONTENT_URI.authority, provider)
    }

    @Test
    fun `an MMS in the thread comes back with the text of its parts`() =
        runTest {
            val mms = mmsRow(threadId = 7)
            provider.mmsMessages = listOf(mms)
            provider.mmsParts = listOf(textPart(mms, "look at this"))

            repository().observeMessages(threadId = 7).test {
                val message = awaitItem().single()

                assertThat(message.body).isEqualTo("look at this")
                assertThat(message.kind).isEqualTo(MessageKind.MMS)
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `the text of a multi-slide MMS is joined in part order`() =
        runTest {
            val mms = mmsRow(threadId = 7)
            provider.mmsMessages = listOf(mms)
            provider.mmsParts = listOf(textPart(mms, "first"), textPart(mms, "second"))

            repository().observeMessages(threadId = 7).test {
                // One message with two text slides, not two messages and not the
                // last slide alone.
                assertThat(awaitItem().single().body).isEqualTo("first\nsecond")
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `an MMS with no parts at all is still a message`() =
        runTest {
            provider.mmsMessages = listOf(mmsRow(threadId = 7))

            repository().observeMessages(threadId = 7).test {
                val message = awaitItem().single()

                // A notification that has not been downloaded yet has no parts
                // (step 1.5d). Dropping the row would make the message vanish
                // rather than appear as something to fetch.
                assertThat(message.body).isEmpty()
                assertThat(message.attachments).isEmpty()
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `an image part becomes an attachment addressed by part id`() =
        runTest {
            val mms = mmsRow(threadId = 7)
            provider.mmsMessages = listOf(mms)
            val image = imagePart(mms, contentType = "image/jpeg")
            provider.mmsParts = listOf(textPart(mms, "look at this"), image)

            repository().observeMessages(threadId = 7).test {
                val attachment = awaitItem().single().attachments.single()

                // The part's own uri, which is what opens the bytes: the `_data`
                // column is a path this app cannot read directly.
                assertThat(attachment.uri).isEqualTo("content://mms/part/${image[Telephony.Mms.Part._ID]}")
                assertThat(attachment.contentType).isEqualTo("image/jpeg")
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `the text part is not also an attachment`() =
        runTest {
            val mms = mmsRow(threadId = 7)
            provider.mmsMessages = listOf(mms)
            provider.mmsParts = listOf(textPart(mms, "look at this"))

            repository().observeMessages(threadId = 7).test {
                assertThat(awaitItem().single().attachments).isEmpty()
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `the SMIL layout part is not an attachment`() =
        runTest {
            val mms = mmsRow(threadId = 7)
            provider.mmsMessages = listOf(mms)
            provider.mmsParts =
                listOf(
                    smilPart(mms),
                    textPart(mms, "look at this"),
                    imagePart(mms, contentType = "image/jpeg"),
                )

            repository().observeMessages(threadId = 7).test {
                val message = awaitItem().single()

                // Every MMS built by a phone carries one: it is the slideshow
                // layout, not content. Shown as an attachment it is a file the
                // user cannot open and did not know they were sent -- and its
                // markup read as text would be the body of the message.
                assertThat(message.attachments.map { it.contentType }).containsExactly("image/jpeg")
                assertThat(message.body).isEqualTo("look at this")
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `an MMS date in seconds sorts correctly against an SMS date in milliseconds`() =
        runTest {
            // TC-READ-05. The provider keeps the two in different units
            // (docs/04 §2), so an MMS read raw is 1970 and sorts to the top of
            // every thread it is in.
            provider.messages =
                listOf(
                    smsRow(threadId = 7, body = "before", date = 1_764_000_001_000L),
                    smsRow(threadId = 7, body = "after", date = 1_764_000_003_000L),
                )
            val mms = mmsRow(threadId = 7, dateSeconds = 1_764_000_002L)
            provider.mmsMessages = listOf(mms)
            provider.mmsParts = listOf(textPart(mms, "between"))

            repository().observeMessages(threadId = 7).test {
                val bodies = awaitItem().map { it.body }

                assertThat(bodies).containsExactly("before", "between", "after").inOrder()
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `an MMS timestamp is in milliseconds, like every other timestamp in the app`() =
        runTest {
            val mms = mmsRow(threadId = 7, dateSeconds = 1_764_000_002L)
            provider.mmsMessages = listOf(mms)

            repository().observeMessages(threadId = 7).test {
                assertThat(awaitItem().single().timestamp).isEqualTo(1_764_000_002_000L)
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `an incoming MMS is addressed from whoever sent it`() =
        runTest {
            val mms = mmsRow(threadId = 7, box = MMS_INBOX)
            provider.mmsMessages = listOf(mms)
            provider.mmsAddresses =
                listOf(
                    address(mms, "+919876500001", type = ADDR_FROM),
                    address(mms, "insert-address-token", type = ADDR_TO),
                )

            repository().observeMessages(threadId = 7).test {
                val message = awaitItem().single()

                assertThat(message.address).isEqualTo("+919876500001")
                assertThat(message.box).isEqualTo(MessageBox.INBOX)
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `a sent MMS is addressed to whoever it went to`() =
        runTest {
            val mms = mmsRow(threadId = 7, box = MMS_SENT)
            provider.mmsMessages = listOf(mms)
            provider.mmsAddresses =
                listOf(
                    // What the platform writes as the sender of our own message.
                    // Read as the address it would be shown as the other party.
                    address(mms, "insert-address-token", type = ADDR_FROM),
                    address(mms, "+919876500001", type = ADDR_TO),
                )

            repository().observeMessages(threadId = 7).test {
                val message = awaitItem().single()

                // `content://sms.address` is the other party whichever direction
                // the message went, and this has to read the same way or a sent
                // MMS would be attributed to a token.
                assertThat(message.address).isEqualTo("+919876500001")
                assertThat(message.box).isEqualTo(MessageBox.SENT)
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `an MMS carries its read flag and its SIM`() =
        runTest {
            provider.mmsMessages =
                listOf(
                    mmsRow(threadId = 7) +
                        mapOf(Telephony.Mms.READ to 1, Telephony.Mms.SUBSCRIPTION_ID to 2),
                )

            repository().observeMessages(threadId = 7).test {
                val message = awaitItem().single()

                assertThat(message.isRead).isTrue()
                assertThat(message.subscriptionId).isEqualTo(2)
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `only the asked-for thread's MMS comes back`() =
        runTest {
            val mine = mmsRow(threadId = 7)
            val other = mmsRow(threadId = 9)
            provider.mmsMessages = listOf(mine, other)
            provider.mmsParts = listOf(textPart(mine, "mine"), textPart(other, "someone else's"))

            repository().observeMessages(threadId = 7).test {
                assertThat(awaitItem().map { it.body }).containsExactly("mine")
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `an SMS and an MMS that share an id are two different messages`() =
        runTest {
            // Both tables count `_id` from 1, so a thread really can hold an SMS
            // and an MMS with the same number. Without `kind` they are one
            // message as far as anything keyed on the id is concerned -- which
            // includes the conversation list's own keys.
            provider.messages = listOf(smsRow(threadId = 7, body = "sms") + (Telephony.Sms._ID to 42L))
            val mms = mmsRow(threadId = 7, id = 42L)
            provider.mmsMessages = listOf(mms)
            provider.mmsParts = listOf(textPart(mms, "mms"))

            repository().observeMessages(threadId = 7).test {
                val messages = awaitItem()

                assertThat(messages.map { it.id }).containsExactly(42L, 42L)
                assertThat(messages.map { it.kind })
                    .containsExactly(MessageKind.SMS, MessageKind.MMS)
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `the parts of every MMS in a thread are read in one query`() =
        runTest {
            val rows = List(3) { mmsRow(threadId = 7) }
            provider.mmsMessages = rows
            provider.mmsParts = rows.map { textPart(it, "slide") }

            repository().observeMessages(threadId = 7).test {
                assertThat(awaitItem()).hasSize(3)

                // One query for the table, not one per message: a thread of
                // photos is exactly where an N+1 read costs the most.
                assertThat(provider.partReads()).isEqualTo(1)
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `a thread with no MMS in it does not read the MMS tables at all`() =
        runTest {
            provider.messages = listOf(smsRow(threadId = 7, body = "hi"))

            repository().observeMessages(threadId = 7).test {
                assertThat(awaitItem()).hasSize(1)

                // Most threads are SMS only, and two empty queries per re-read
                // is two IPC round trips for nothing.
                assertThat(provider.partReads()).isEqualTo(0)
                assertThat(provider.addressReads()).isEqualTo(0)
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `marking a thread read marks its MMS rows too`() =
        runTest {
            provider.messages = listOf(smsRow(threadId = 7, body = "hi"))
            provider.mmsMessages = listOf(mmsRow(threadId = 7))

            repository().markThreadRead(threadId = 7)

            // Without this the thread stays bold after the user has read it: the
            // inbox's unread flag comes from the thread row, which the provider
            // computes from both tables.
            assertThat(provider.mmsMessages.single()[Telephony.Mms.READ]).isEqualTo(1)
            assertThat(provider.messages.single()[Telephony.Sms.READ]).isEqualTo(1)
        }

    @Test
    fun `only unread MMS rows are touched`() =
        runTest {
            provider.mmsMessages =
                listOf(
                    mmsRow(threadId = 7) + (Telephony.Mms.READ to 1),
                    mmsRow(threadId = 7) + (Telephony.Mms.READ to 0),
                )

            repository().markThreadRead(threadId = 7)

            // Same reason as the SMS half (docs/07 §3.6): a no-op update still
            // notifies the `ContentObserver`, so every open query would re-run
            // for a write that changed nothing.
            //
            // Asserted on the arguments rather than on the text of the selection:
            // `"thread_id = ?"` contains the string `"read"` -- it is in
            // "th-read-_id" -- so a `contains` on the column name passes with the
            // filter gone. A mutation had to point that out.
            val mmsUpdates = provider.updates.filter { it.uri.authority == Telephony.Mms.CONTENT_URI.authority }
            assertThat(mmsUpdates.single().args).containsExactly("7", "0").inOrder()
        }

    @Test
    fun `marking a downloaded message seen leaves the SMS that shares its id alone`() =
        runTest {
            // The whole reason `markSeen` takes a `Message` rather than an id.
            // Both tables count `_id` from 1 (docs/04 §3), so an id alone marks
            // whichever SMS happens to carry the same number: a notification the
            // user cannot clear, and a message they never saw shown as seen.
            provider.messages =
                listOf(smsRow(threadId = 7, body = "sms") + (Telephony.Sms._ID to 42L) + (Telephony.Sms.SEEN to 0))
            provider.mmsMessages = listOf(mmsRow(threadId = 7, id = 42L) + (Telephony.Mms.SEEN to 0))

            repository().markSeen(storedMms(id = 42L, threadId = 7))

            assertThat(provider.mmsMessages.single()[Telephony.Mms.SEEN]).isEqualTo(1)
            // `read` untouched: docs/10 §4 wants the system's own notification
            // suppressed, not the photo shown as read in an inbox nobody opened.
            assertThat(provider.mmsMessages.single()[Telephony.Mms.READ]).isEqualTo(0)
            assertThat(provider.messages.single()[Telephony.Sms.SEEN]).isEqualTo(0)
        }

    @Test
    fun `an MMS that is already seen is not written again`() =
        runTest {
            provider.mmsMessages = listOf(mmsRow(threadId = 7, id = 42L) + (Telephony.Mms.SEEN to 0))

            repository().markSeen(storedMms(id = 42L, threadId = 7))

            // Asserted on the arguments rather than the text of the selection,
            // for the reason the mark-read test above gives: `"_id = ?"` would
            // pass a `contains` on the column name with the filter gone. A
            // no-op update still notifies the `ContentObserver`, so every open
            // query re-runs for a write that changed nothing.
            val mmsUpdates = provider.updates.filter { it.uri.authority == Telephony.Mms.CONTENT_URI.authority }
            assertThat(mmsUpdates.single().args).containsExactly("42", "0").inOrder()
        }

    // ---- the card description of an RCS business message is metadata, not an attachment (ADR-0031) ----

    private fun botPart(
        mms: Map<String, Any?>,
        contentType: String = BOT_V1_0,
    ) = part(mms, contentType) + (Telephony.Mms.Part.TEXT to """{"card":"synthetic"}""")

    private suspend fun TestScope.attachmentTypesOf(
        vararg parts: (Map<String, Any?>) -> Map<String, Any?>,
    ): List<String> {
        val mms = mmsRow(threadId = 7)
        provider.mmsMessages = listOf(mms)
        provider.mmsParts = parts.map { it(mms) }
        var seen = emptyList<String>()
        repository().observeMessages(threadId = 7).test {
            seen = awaitItem().single().attachments.map { it.contentType }
            cancelAndIgnoreRemainingEvents()
        }
        return seen
    }

    @Test
    fun `the bot message part is not an attachment, and the picture beside it is`() =
        runTest {
            val mms = mmsRow(threadId = 7)
            provider.mmsMessages = listOf(mms)
            provider.mmsParts = listOf(smilPart(mms), botPart(mms), imagePart(mms, "image/jpeg"))

            repository().observeMessages(threadId = 7).test {
                val message = awaitItem().single()

                assertThat(message.attachments.map { it.contentType }).containsExactly("image/jpeg")
                // Its JSON is not the message's text either.
                assertThat(message.body).isEmpty()
                cancelAndIgnoreRemainingEvents()
            }
        }

    /** The type is versioned: the family is matched, not `v1.0`. Case does not matter in a media type. */
    @Test
    fun `every version of the bot message type is dropped, in any case`() =
        runTest {
            for (type in listOf(
                BOT_V1_0,
                "application/vnd.gsma.botmessage.v1.1+json",
                "application/vnd.gsma.botmessage.v2.0+json",
                "Application/VND.GSMA.BotMessage.v1.0+JSON",
            )) {
                assertThat(
                    attachmentTypesOf({ botPart(it, type) }, { imagePart(it, "image/png") }),
                ).containsExactly("image/png")
            }
        }

    /** The other direction: what only resembles it stays an attachment, so nothing real is hidden. */
    @Test
    fun `other application types, including other GSMA ones, stay attachments`() =
        runTest {
            val real =
                listOf(
                    "application/pdf",
                    "video/mp4",
                    "application/vnd.gsma.rcs.ft-http+xml",
                    "application/vnd.gsma.botmessage",
                )
            for (type in real) {
                assertThat(attachmentTypesOf({ part(it, type) }, { imagePart(it, "image/jpeg") }))
                    .containsExactly(type, "image/jpeg")
                    .inOrder()
            }
        }

    /** Never an empty bubble: dropped alone it would leave nothing to show, so it stays and the bubble names it. */
    @Test
    fun `a message whose only part is the bot message keeps it, so the bubble is not empty`() =
        runTest {
            assertThat(attachmentTypesOf({ smilPart(it) }, { botPart(it) })).containsExactly(BOT_V1_0)
        }

    /** With text there is something to show, so the metadata goes and the text stays. */
    @Test
    fun `a bot message beside text only drops the metadata`() =
        runTest {
            val mms = mmsRow(threadId = 7)
            provider.mmsMessages = listOf(mms)
            provider.mmsParts = listOf(botPart(mms), textPart(mms, "your statement is ready"))

            repository().observeMessages(threadId = 7).test {
                val message = awaitItem().single()

                assertThat(message.attachments).isEmpty()
                assertThat(message.body).isEqualTo("your statement is ready")
                cancelAndIgnoreRemainingEvents()
            }
        }

    /** A blank text part is no text: the bubble would be empty, so the metadata stays. */
    @Test
    fun `a blank text part does not count as something to show`() =
        runTest {
            val mms = mmsRow(threadId = 7)
            provider.mmsMessages = listOf(mms)
            provider.mmsParts = listOf(botPart(mms), textPart(mms, "   "))

            repository().observeMessages(threadId = 7).test {
                assertThat(awaitItem().single().attachments.map { it.contentType }).containsExactly(BOT_V1_0)
                cancelAndIgnoreRemainingEvents()
            }
        }

    private fun TestScope.repository() =
        TelephonyMessageRepository(
            ApplicationProvider.getApplicationContext<Context>(),
            StandardTestDispatcher(testScheduler),
        )

    private fun storedMms(
        id: Long,
        threadId: Long,
    ) = Message(
        id = id,
        threadId = threadId,
        address = "+919876500001",
        body = "",
        timestamp = 1_764_000_002_000L,
        box = MessageBox.INBOX,
        isRead = false,
        kind = MessageKind.MMS,
    )

    private fun smsRow(
        threadId: Long,
        body: String,
        date: Long = 1_000L,
    ) = mapOf<String, Any?>(
        Telephony.Sms._ID to nextId++,
        Telephony.Sms.THREAD_ID to threadId,
        Telephony.Sms.ADDRESS to "+919876500001",
        Telephony.Sms.BODY to body,
        Telephony.Sms.DATE to date,
        Telephony.Sms.TYPE to Telephony.Sms.MESSAGE_TYPE_INBOX,
        Telephony.Sms.READ to 0,
        Telephony.Sms.SUBSCRIPTION_ID to Message.UNKNOWN_SUBSCRIPTION,
    )

    private fun mmsRow(
        threadId: Long,
        id: Long = nextId++,
        dateSeconds: Long = 1_764_000_002L,
        box: Int = MMS_INBOX,
    ) = mapOf<String, Any?>(
        Telephony.Mms._ID to id,
        Telephony.Mms.THREAD_ID to threadId,
        Telephony.Mms.DATE to dateSeconds,
        Telephony.Mms.MESSAGE_BOX to box,
        Telephony.Mms.READ to 0,
        Telephony.Mms.SUBSCRIPTION_ID to Message.UNKNOWN_SUBSCRIPTION,
    )

    private fun textPart(
        mms: Map<String, Any?>,
        text: String,
    ) = part(mms, contentType = "text/plain") + (Telephony.Mms.Part.TEXT to text)

    private fun imagePart(
        mms: Map<String, Any?>,
        contentType: String,
    ) = part(mms, contentType) + (Telephony.Mms.Part._DATA to "/data/user/0/app/parts/PART_1")

    private fun smilPart(mms: Map<String, Any?>) =
        part(mms, contentType = "application/smil") + (Telephony.Mms.Part.TEXT to "<smil><body/></smil>")

    private fun part(
        mms: Map<String, Any?>,
        contentType: String,
    ) = mapOf<String, Any?>(
        Telephony.Mms.Part._ID to nextId++,
        Telephony.Mms.Part.MSG_ID to mms[Telephony.Mms._ID],
        Telephony.Mms.Part.CONTENT_TYPE to contentType,
    )

    private fun address(
        mms: Map<String, Any?>,
        address: String,
        type: Int,
    ) = mapOf<String, Any?>(
        Telephony.Mms.Addr.MSG_ID to mms[Telephony.Mms._ID],
        Telephony.Mms.Addr.ADDRESS to address,
        Telephony.Mms.Addr.TYPE to type,
    )

    private companion object {
        /** `msg_box` values, which are not the SMS `type` values (docs/04 §2). */
        const val MMS_INBOX = Telephony.Mms.MESSAGE_BOX_INBOX

        const val BOT_V1_0 = "application/vnd.gsma.botmessage.v1.0+json"
        const val MMS_SENT = Telephony.Mms.MESSAGE_BOX_SENT

        /** `addr.type`: 137 is who it came from, 151 is who it went to (docs/04 §2). */
        const val ADDR_FROM = 137
        const val ADDR_TO = 151
    }
}
