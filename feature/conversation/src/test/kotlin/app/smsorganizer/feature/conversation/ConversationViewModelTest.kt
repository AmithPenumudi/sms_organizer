package app.smsorganizer.feature.conversation

import app.cash.turbine.test
import app.smsorganizer.core.domain.ArchiveConversation
import app.smsorganizer.core.domain.BlockSender
import app.smsorganizer.core.domain.DeleteMessages
import app.smsorganizer.core.domain.DownloadWaitingMms
import app.smsorganizer.core.domain.ExplainCategory
import app.smsorganizer.core.domain.MarkConversationRead
import app.smsorganizer.core.domain.MarkRead
import app.smsorganizer.core.domain.MuteConversation
import app.smsorganizer.core.domain.ObserveConversation
import app.smsorganizer.core.domain.PinConversation
import app.smsorganizer.core.domain.RecipientGuard
import app.smsorganizer.core.domain.RetrySend
import app.smsorganizer.core.domain.ScheduleMessage
import app.smsorganizer.core.domain.SendMessage
import app.smsorganizer.core.model.Category
import app.smsorganizer.core.model.CategoryExplanation
import app.smsorganizer.core.model.CategoryExplanation.Basis
import app.smsorganizer.core.model.Classification
import app.smsorganizer.core.model.Contact
import app.smsorganizer.core.model.ContactTarget
import app.smsorganizer.core.model.Message
import app.smsorganizer.core.model.MessageBox
import app.smsorganizer.core.model.MessageKind
import app.smsorganizer.core.model.MessageLabel
import app.smsorganizer.core.model.MessageRef
import app.smsorganizer.core.model.MmsDownloadRequest
import app.smsorganizer.core.model.MmsWaiting
import app.smsorganizer.core.model.Reason
import app.smsorganizer.core.model.ScheduleNotice
import app.smsorganizer.core.model.SendOutcome
import app.smsorganizer.core.model.SenderBlockKey
import app.smsorganizer.core.model.SenderBlockKind
import app.smsorganizer.core.model.Sim
import app.smsorganizer.core.testing.FakeAlarmScheduler
import app.smsorganizer.core.testing.FakeBlockedSenderRepository
import app.smsorganizer.core.testing.FakeContactRepository
import app.smsorganizer.core.testing.FakeConversationMetaRepository
import app.smsorganizer.core.testing.FakeLabelRepository
import app.smsorganizer.core.testing.FakeMessageRepository
import app.smsorganizer.core.testing.FakeNotifier
import app.smsorganizer.core.testing.FakeScheduledMessageRepository
import app.smsorganizer.core.testing.FakeSimRepository
import app.smsorganizer.core.testing.FakeSmsGateway
import app.smsorganizer.core.testing.forgetNothing
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ConversationViewModelTest {
    private val messages = FakeMessageRepository()
    private val gateway = FakeSmsGateway()
    private val sims = FakeSimRepository()
    private val blocked = FakeBlockedSenderRepository()
    private val labels = FakeLabelRepository()
    private val meta = FakeConversationMetaRepository()
    private val scheduled = FakeScheduledMessageRepository()
    private val alarms = FakeAlarmScheduler()

    /** Every waiting row the screen asked for, through the real use case. */
    private val asked = mutableListOf<MmsDownloadRequest>()

    @Before
    fun setMainDispatcher() {
        // viewModelScope is hard-wired to Dispatchers.Main.
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @After
    fun resetMainDispatcher() = Dispatchers.resetMain()

    /**
     * An open thread that has not been read yet is not an empty thread, and the
     * screen shows different things for the two. A first frame claiming "no
     * messages" that then filled in would be a bug the user sees.
     */
    @Test
    fun `a conversation starts out loading, not empty`() =
        runTest {
            val state = viewModel().uiState.value

            assertThat(state.isLoading).isTrue()
            assertThat(state.isEmpty).isFalse()
        }

    @Test
    fun `the messages and the contact's name reach the state`() =
        runTest {
            messages.messages.value = listOf(message())

            viewModel(saved = mapOf("+919876500000" to Contact("Sakura"))).uiState.test {
                val loaded = awaitItem()

                assertThat(loaded.isLoading).isFalse()
                assertThat(loaded.title).isEqualTo("Sakura")
                assertThat(loaded.messages.single().body).isEqualTo("See you at 7")
                cancelAndIgnoreRemainingEvents()
            }
        }

    /**
     * What the contacts app can be asked about this sender (FR-M17, step
     * 1.7c), which is a pure pass-through and still worth a case: **the
     * mutation that dropped it on the way through survived the whole suite.**
     * The domain tests see the field on the `ConversationDetail` and the screen
     * tests take it as given, so without this the feature could be dead in the
     * app with every other test green.
     *
     * Asserted through the real `ObserveConversation`, so what is pinned is the
     * whole path from an unsaved address to the state the bar reads.
     */
    @Test
    fun `what the contacts app can be asked about the sender reaches the state`() =
        runTest {
            messages.messages.value = listOf(message())

            viewModel().uiState.test {
                assertThat(awaitItem().contactTarget).isEqualTo(ContactTarget.Unsaved("+919876500000"))
                cancelAndIgnoreRemainingEvents()
            }
        }

    /**
     * The per-message sender names a group thread needs (step 1.5b). Worth its
     * own case because the state has to carry them *as well as* the title: the
     * two are built from the same lookups and a screen showing one without the
     * other names everybody in the bar and nobody in the bubbles.
     */
    @Test
    fun `the sender of each message in a group thread reaches the state`() =
        runTest {
            messages.messages.value =
                listOf(message(), message(id = 2).copy(address = "+919876500001"))

            viewModel(saved = mapOf("+919876500000" to Contact("Sakura"))).uiState.test {
                val loaded = awaitItem()

                assertThat(loaded.title).isEqualTo("Sakura, +919876500001")
                assertThat(loaded.senderNames)
                    .containsExactly("+919876500000", "Sakura", "+919876500001", "+919876500001")
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `a one-to-one thread reaches the state with no sender names`() =
        runTest {
            messages.messages.value = listOf(message())

            viewModel(saved = mapOf("+919876500000" to Contact("Sakura"))).uiState.test {
                assertThat(awaitItem().senderNames).isEmpty()
                cancelAndIgnoreRemainingEvents()
            }
        }

    /** An unsaved sender is named by the address the messages came from. */
    @Test
    fun `an unsaved sender is titled with their address`() =
        runTest {
            messages.messages.value = listOf(message())

            viewModel().uiState.test {
                assertThat(awaitItem().title).isEqualTo("+919876500000")
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `the thread asked for is the thread opened`() =
        runTest {
            viewModel(threadId = 42).uiState.test {
                awaitItem()
                assertThat(messages.requestedThreadIds).containsExactly(42L)
                cancelAndIgnoreRemainingEvents()
            }
        }

    /** A thread the user emptied is empty, not stuck loading. */
    @Test
    fun `a thread with no messages settles as empty`() =
        runTest {
            messages.messages.value = emptyList()

            viewModel().uiState.test {
                val loaded = awaitItem()

                assertThat(loaded.isLoading).isFalse()
                assertThat(loaded.isEmpty).isTrue()
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `a new message arriving reaches the open conversation`() =
        runTest {
            messages.messages.value = listOf(message())

            viewModel().uiState.test {
                assertThat(awaitItem().messages).hasSize(1)

                messages.messages.value = listOf(message(), message(id = 2, body = "On my way"))

                assertThat(awaitItem().messages.map { it.body })
                    .containsExactly("See you at 7", "On my way")
                    .inOrder()
                cancelAndIgnoreRemainingEvents()
            }
        }

    // --- Sending (step 1.4d, TC-TX-04) ---

    @Test
    fun `an empty draft cannot be sent, a typed one can`() =
        runTest {
            messages.messages.value = listOf(message())
            val model = viewModel()

            model.uiState.test {
                assertThat(awaitItem().canSend).isFalse()

                model.onDraftChange("On my way")

                val typed = awaitItem()
                assertThat(typed.draft).isEqualTo("On my way")
                assertThat(typed.canSend).isTrue()
                cancelAndIgnoreRemainingEvents()
            }
        }

    /** Whitespace is not a message, and the platform divides it into zero parts. */
    @Test
    fun `a draft of spaces cannot be sent`() =
        runTest {
            messages.messages.value = listOf(message())
            val model = viewModel()

            model.uiState.test {
                awaitItem()
                model.onDraftChange("   ")

                assertThat(awaitItem().canSend).isFalse()
                cancelAndIgnoreRemainingEvents()
            }
        }

    /**
     * A thread with nothing in it has nobody to reply to -- the address comes
     * from the messages, and writing to a new recipient is the compose screen
     * (step 1.4e). The button stays disabled rather than sending to "".
     */
    @Test
    fun `a thread with no messages has nobody to send to`() =
        runTest {
            messages.messages.value = emptyList()
            val model = viewModel()

            model.uiState.test {
                awaitItem()
                model.onDraftChange("Hello?")

                assertThat(awaitItem().canSend).isFalse()
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `scheduling stores the draft for later, arms it, clears the box and says when`() =
        runTest {
            messages.messages.value = listOf(message())
            val model = viewModel()

            model.uiState.test {
                awaitItem()
                model.onDraftChange("Happy birthday")
                awaitItem()
                model.onSchedule(LATER)
                val state = expectMostRecentItem()

                assertThat(state.draft).isEmpty()
                assertThat(state.scheduleNotice).isEqualTo(ScheduleNotice.Scheduled(LATER))
                cancelAndIgnoreRemainingEvents()
            }

            val row = scheduled.rows.values.single()
            assertThat(row.body).isEqualTo("Happy birthday")
            assertThat(row.address).isEqualTo("+919876500000")
            assertThat(alarms.armed.values).containsExactly(LATER)
            assertThat(gateway.sent).isEmpty()
        }

    @Test
    fun `a draft that could not be scheduled stays in the box and the user is told`() =
        runTest {
            scheduled.failure = IllegalStateException("disk")
            messages.messages.value = listOf(message())
            val model = viewModel()

            model.uiState.test {
                awaitItem()
                model.onDraftChange("Happy birthday")
                awaitItem()
                model.onSchedule(LATER)
                val state = expectMostRecentItem()

                assertThat(state.draft).isEqualTo("Happy birthday")
                assertThat(state.scheduleNotice).isEqualTo(ScheduleNotice.Failed)
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `scheduling an empty draft does nothing and dismissing clears the notice`() =
        runTest {
            messages.messages.value = listOf(message())
            val model = viewModel()

            model.uiState.test {
                awaitItem()
                model.onSchedule(LATER)
                expectNoEvents()
                model.onDraftChange("hi")
                awaitItem()
                model.onSchedule(LATER)
                assertThat(expectMostRecentItem().scheduleNotice).isNotNull()
                model.scheduling.dismiss()
                assertThat(expectMostRecentItem().scheduleNotice).isNull()
                cancelAndIgnoreRemainingEvents()
            }
            assertThat(scheduled.rows).hasSize(1)
        }

    @Test
    fun `sending hands the radio the draft, addressed to the thread`() =
        runTest {
            messages.messages.value = listOf(message())
            val model = viewModel()

            model.uiState.test {
                awaitItem()
                model.onDraftChange("On my way")
                awaitItem()
                model.onSend()
                cancelAndIgnoreRemainingEvents()
            }

            val sent = gateway.sent.single()
            assertThat(sent.body).isEqualTo("On my way")
            assertThat(sent.address).isEqualTo("+919876500000")
            assertThat(sent.box).isEqualTo(MessageBox.OUTBOX)
        }

    /** The bubble is what shows the message now; leaving the text behind would send it twice. */
    @Test
    fun `the draft is cleared once it has been sent`() =
        runTest {
            messages.messages.value = listOf(message())
            val model = viewModel()

            model.uiState.test {
                awaitItem()
                model.onDraftChange("On my way")
                awaitItem()
                model.onSend()

                assertThat(awaitItem().draft).isEmpty()
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `nothing is sent for an empty draft, however hard the button is pressed`() =
        runTest {
            messages.messages.value = listOf(message())
            val model = viewModel()

            model.uiState.test {
                awaitItem()
                model.onSend()
                cancelAndIgnoreRemainingEvents()
            }

            assertThat(gateway.sent).isEmpty()
        }

    /**
     * The words are the only thing the user would lose. `SendMessage` refuses a
     * blank body or a missing recipient itself, so nothing goes out either way
     * -- but the draft is cleared on the way, and clearing it for a send that
     * never happened would throw away what they typed with nothing to show for
     * it and nowhere to get it back from.
     */
    @Test
    fun `a send that cannot happen leaves the typed words where they are`() =
        runTest {
            messages.messages.value = emptyList()
            val model = viewModel()

            model.uiState.test {
                awaitItem()
                model.onDraftChange("Hello?")
                awaitItem()
                model.onSend()

                assertThat(model.uiState.value.draft).isEqualTo("Hello?")
                cancelAndIgnoreRemainingEvents()
            }

            assertThat(gateway.sent).isEmpty()
        }

    /**
     * `SendMessage` rethrows what the radio threw, because a receiver or a
     * service has to log it. Here there is nobody above to catch it -- a
     * `viewModelScope` coroutine that throws takes the process with it -- and
     * the row is already marked failed, which is what the user sees.
     */
    @Test
    fun `a send the platform refuses does not take the app down`() =
        runTest {
            messages.messages.value = listOf(message())
            gateway.failure = SecurityException("no SMS role")
            val model = viewModel()

            model.uiState.test {
                awaitItem()
                model.onDraftChange("On my way")
                awaitItem()
                model.onSend()
                cancelAndIgnoreRemainingEvents()
            }

            assertThat(messages.outcomes.map { it.second })
                .contains(SendOutcome.Failed(SendOutcome.Failed.GENERIC_FAILURE))
        }

    // --- The SIM picker (FR-M4) ---

    @Test
    fun `a single-SIM phone is offered no choice and sends on the platform default`() =
        runTest {
            sims.sims = listOf(JIO)
            messages.messages.value = listOf(message())

            viewModel().uiState.test {
                val loaded = awaitItem()

                assertThat(loaded.offersSimChoice).isFalse()
                assertThat(loaded.sendingSubscriptionId).isEqualTo(Message.UNKNOWN_SUBSCRIPTION)
                cancelAndIgnoreRemainingEvents()
            }
        }

    /**
     * FR-M4's default: the SIM this conversation last used, read from `sub_id`
     * on its newest message. Remembering a choice the user made and then left
     * needs somewhere to persist it, which is step 1.8.
     */
    @Test
    fun `the picker starts on the SIM the thread last used`() =
        runTest {
            sims.sims = listOf(JIO, AIRTEL)
            messages.messages.value = listOf(message(subscriptionId = AIRTEL.subscriptionId))

            viewModel().uiState.test {
                val loaded = awaitItem()

                assertThat(loaded.offersSimChoice).isTrue()
                assertThat(loaded.sendingSubscriptionId).isEqualTo(AIRTEL.subscriptionId)
                assertThat(loaded.sendingSim?.displayName).isEqualTo("Airtel")
                cancelAndIgnoreRemainingEvents()
            }
        }

    /**
     * A thread whose last message came on a SIM that is no longer in the phone,
     * and a thread that never carried one at all (`sub_id` is -1 on a phone that
     * was single-SIM at the time). Either way the picker has to name a SIM that
     * exists, or it would say nothing while claiming to offer a choice.
     */
    @Test
    fun `a SIM the phone no longer has falls back to the first one`() =
        runTest {
            sims.sims = listOf(JIO, AIRTEL)
            messages.messages.value = listOf(message(subscriptionId = 99))

            viewModel().uiState.test {
                assertThat(awaitItem().sendingSubscriptionId).isEqualTo(JIO.subscriptionId)
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `the message goes out on the SIM the user picked`() =
        runTest {
            sims.sims = listOf(JIO, AIRTEL)
            messages.messages.value = listOf(message(subscriptionId = JIO.subscriptionId))
            val model = viewModel()

            model.uiState.test {
                awaitItem()
                model.onSelectSim(AIRTEL.subscriptionId)
                assertThat(awaitItem().sendingSubscriptionId).isEqualTo(AIRTEL.subscriptionId)

                model.onDraftChange("On my way")
                awaitItem()
                model.onSend()
                cancelAndIgnoreRemainingEvents()
            }

            assertThat(gateway.sent.single().subscriptionId).isEqualTo(AIRTEL.subscriptionId)
        }

    /**
     * The choice is the user's until they change it. Deriving it from the thread
     * on every emission would undo it the moment a message arrived -- including
     * the one they just sent, and including an incoming one on the other SIM.
     */
    @Test
    fun `a message arriving does not move the picker off the user's choice`() =
        runTest {
            sims.sims = listOf(JIO, AIRTEL)
            messages.messages.value = listOf(message(subscriptionId = JIO.subscriptionId))
            val model = viewModel()

            model.uiState.test {
                awaitItem()
                model.onSelectSim(AIRTEL.subscriptionId)
                awaitItem()

                messages.messages.value =
                    listOf(
                        message(subscriptionId = JIO.subscriptionId),
                        message(id = 2, body = "Where are you?", subscriptionId = JIO.subscriptionId),
                    )

                assertThat(awaitItem().sendingSubscriptionId).isEqualTo(AIRTEL.subscriptionId)
                cancelAndIgnoreRemainingEvents()
            }
        }

    /** One binder call into the phone process per open thread, not one per emission. */
    @Test
    fun `the SIM list is read once for the whole conversation`() =
        runTest {
            sims.sims = listOf(JIO, AIRTEL)
            messages.messages.value = listOf(message())
            val model = viewModel()

            model.uiState.test {
                awaitItem()
                messages.messages.value = listOf(message(), message(id = 2))
                awaitItem()
                cancelAndIgnoreRemainingEvents()
            }

            assertThat(sims.reads).isEqualTo(1)
        }

    // --- Retry (step 1.4c's RetrySend, reached from the bubble) ---

    @Test
    fun `retrying a failed message puts it back in the outbox and sends it again`() =
        runTest {
            val failed = message(box = MessageBox.FAILED)
            messages.messages.value = listOf(failed)
            messages.rows[1] = failed
            val model = viewModel()

            model.uiState.test {
                awaitItem()
                model.onRetry(1)
                cancelAndIgnoreRemainingEvents()
            }

            assertThat(messages.outcomes).contains(1L to SendOutcome.Sending)
            assertThat(gateway.sent.single().id).isEqualTo(1L)
        }

    @Test
    fun `a retry the platform refuses does not take the app down`() =
        runTest {
            val failed = message(box = MessageBox.FAILED)
            messages.messages.value = listOf(failed)
            messages.rows[1] = failed
            gateway.failure = SecurityException("no SMS role")
            val model = viewModel()

            model.uiState.test {
                awaitItem()
                model.onRetry(1)
                cancelAndIgnoreRemainingEvents()
            }

            assertThat(messages.outcomes.map { it.second })
                .contains(SendOutcome.Failed(SendOutcome.Failed.GENERIC_FAILURE))
        }

    @Test
    fun `the button on a waiting bubble asks for that message`() =
        runTest {
            messages.waitingRequests[WAITING_ROW] =
                MmsDownloadRequest(
                    messageId = WAITING_ROW,
                    contentLocation = "http://mmsc.example.in/fetch?id=5Cprdz",
                    subscriptionId = 2,
                    expiresAt = NOW + 86_400_000L,
                )
            val model = viewModel()

            model.uiState.test {
                awaitItem()
                model.onDownload(WAITING_ROW)
                cancelAndIgnoreRemainingEvents()
            }

            // Through the real use case, so what is asserted is that the id the
            // bubble carries reaches the provider read and the platform call --
            // not that a lambda was invoked (step 1.5d-ii).
            assertThat(asked.map { it.messageId }).containsExactly(WAITING_ROW)
            assertThat(messages.clearedDownloadFailures).containsExactly(WAITING_ROW)
        }

    @Test
    fun `a button tapped on a row that is gone changes nothing and does not crash`() =
        runTest {
            val model = viewModel()

            model.uiState.test {
                awaitItem()
                // The thread was deleted, or the message arrived while the
                // finger was on its way down. Nothing in the map is that case.
                model.onDownload(WAITING_ROW)
                cancelAndIgnoreRemainingEvents()
            }

            assertThat(asked).isEmpty()
        }

    /**
     * FR-M12 from the thread. The address blocked is the thread's own -- the one
     * a reply would go to -- and what is stored is the brand, which is
     * `BlockSender`'s rule and the reason the real use case is here rather than
     * a lambda.
     */
    @Test
    fun `blocking the sender blocks the brand this thread is with`() =
        runTest {
            messages.messages.value = listOf(message().copy(address = "AX-HDFCBK-T"))
            val model = viewModel()

            model.uiState.test {
                awaitItem()
                model.onBlockSender()
                cancelAndIgnoreRemainingEvents()
            }

            // The brand, not the header this thread happened to arrive by
            // (TC-BLK-02). Spelled out rather than asked of the parser, which a
            // feature module cannot see (docs/03 §1) -- and which is the point:
            // the screen does not get an opinion about who a sender is.
            assertThat(blocked.blocked.value)
                .containsExactly(SenderBlockKey(SenderBlockKind.BRAND, "HDFCBK"))
        }

    /**
     * The other hole the mutation run found: blocking by what the bar *says*
     * instead of by the address the thread is with. In a thread with a saved
     * contact those are different strings, and the name is not a sender -- it
     * would be stored as an unparseable address and block nobody.
     */
    @Test
    fun `blocking a saved contact's thread blocks their number, not their name`() =
        runTest {
            messages.messages.value = listOf(message().copy(address = "+919876500000"))
            val model = viewModel(saved = mapOf("+919876500000" to Contact("Sakura")))

            model.uiState.test {
                // The title is the contact's name by now, which is the string
                // this must not block on.
                assertThat(awaitItem().title).isEqualTo("Sakura")
                model.onBlockSender()
                cancelAndIgnoreRemainingEvents()
            }

            assertThat(blocked.blocked.value)
                .containsExactly(SenderBlockKey(SenderBlockKind.NUMBER, "9876500000"))
        }

    @Test
    fun `blocking a thread with nobody in it blocks nothing`() =
        runTest {
            val model = viewModel()

            model.uiState.test {
                awaitItem()
                // An empty thread has no address in it, so there is nothing to
                // block -- and an empty string is not a sender.
                model.onBlockSender()
                cancelAndIgnoreRemainingEvents()
            }

            assertThat(blocked.blocked.value).isEmpty()
        }

    /** A group would have to be asked which sender; this step builds no picker. */
    @Test
    fun `blocking is refused in a thread more than one person has sent to`() =
        runTest {
            messages.messages.value =
                listOf(
                    message().copy(address = "+919876500000"),
                    message().copy(id = 2, address = "+919876500001"),
                )
            val model = viewModel()

            model.uiState.test {
                awaitItem()
                model.onBlockSender()
                cancelAndIgnoreRemainingEvents()
            }

            assertThat(blocked.blocked.value).isEmpty()
        }

    // ---- The OTP chip (FR-S4, step 2.3a) ----

    /**
     * A pass-through, and the kind a mutant has dropped before (1.7c's contact
     * target): the domain test sees the field and the screen test takes it as given.
     */
    @Test
    fun `the codes of a thread's messages reach the state`() =
        runTest {
            messages.messages.value = listOf(message(id = 1))
            labels.otpsByThread.value = mapOf(7L to mapOf(MessageRef(1, MessageKind.SMS) to "483921"))

            viewModel().uiState.test {
                assertThat(awaitItem().otps).containsExactly(MessageRef(1, MessageKind.SMS), "483921")
                cancelAndIgnoreRemainingEvents()
            }
        }

    // ---- "Why this category?" (step 2.2d) ----

    @Test
    fun `asking why reads the newest message's label and puts the answer in the state`() =
        runTest {
            messages.messages.value = listOf(message(id = 1), message(id = 2))
            labels.save(label(1, Category.PROMOTIONAL, Reason.CONTENT), messageDate = 1)
            labels.save(label(2, Category.TRANSACTIONAL, Reason.DLT_SUFFIX), messageDate = 2)
            val viewModel = viewModel()

            viewModel.uiState.test {
                awaitItem()
                viewModel.onWhyThisCategory()

                assertThat(expectMostRecentItem().explanation)
                    .isEqualTo(CategoryExplanation(Category.TRANSACTIONAL, Basis.DLT_SUFFIX))
                cancelAndIgnoreRemainingEvents()
            }
        }

    /**
     * TC-SCAN-19 (step 2.34), the case as observed: a thread the user has only ever sent to. Nothing arrives in it to be
     * classified, so "not sorted yet" would wait for ever.
     */
    @Test
    fun `a thread with only sent messages is not told it is waiting to be sorted`() =
        runTest {
            messages.messages.value =
                listOf(message(id = 1, box = MessageBox.SENT), message(id = 2, box = MessageBox.SENT))
            val viewModel = viewModel()

            viewModel.uiState.test {
                awaitItem()
                viewModel.onWhyThisCategory()

                assertThat(expectMostRecentItem().explanation)
                    .isEqualTo(CategoryExplanation(Category.PERSONAL, Basis.NOTHING_RECEIVED))
                cancelAndIgnoreRemainingEvents()
            }
        }

    /**
     * The same defect from the other side, and the commoner one: the user's own reply is the newest message, and it can
     * never have a label. The thread **is** sorted -- by the message it replied to -- and must say so.
     */
    @Test
    fun `a reply sent last does not hide the label of the message it answered`() =
        runTest {
            messages.messages.value = listOf(message(id = 1), message(id = 2, box = MessageBox.SENT))
            labels.save(label(1, Category.TRANSACTIONAL, Reason.DLT_SUFFIX), messageDate = 1)
            val viewModel = viewModel()

            viewModel.uiState.test {
                awaitItem()
                viewModel.onWhyThisCategory()

                assertThat(expectMostRecentItem().explanation)
                    .isEqualTo(CategoryExplanation(Category.TRANSACTIONAL, Basis.DLT_SUFFIX))
                cancelAndIgnoreRemainingEvents()
            }
        }

    /**
     * A message waiting at the carrier **will** be sorted -- when it is downloaded and classified -- so it keeps the
     * waiting explanation. Only a thread where nothing can arrive is told otherwise.
     */
    @Test
    fun `a thread whose only received message is still waiting to download is still waiting to be sorted`() =
        runTest {
            messages.messages.value = listOf(message(id = 1).copy(waiting = MmsWaiting()))
            val viewModel = viewModel()

            viewModel.uiState.test {
                awaitItem()
                viewModel.onWhyThisCategory()

                assertThat(expectMostRecentItem().explanation)
                    .isEqualTo(CategoryExplanation(Category.PERSONAL, Basis.NOT_SORTED_YET))
                cancelAndIgnoreRemainingEvents()
            }
        }

    /** A group is Personal by rule (docs/05 §7), whatever its newest message was labelled. */
    @Test
    fun `a group thread's answer is the group rule and not a label`() =
        runTest {
            messages.messages.value =
                listOf(message(id = 1), message(id = 2).copy(address = "+919876500001"))
            labels.save(label(2, Category.PROMOTIONAL, Reason.CONTENT), messageDate = 2)
            val viewModel = viewModel()

            viewModel.uiState.test {
                awaitItem()
                viewModel.onWhyThisCategory()

                assertThat(expectMostRecentItem().explanation)
                    .isEqualTo(CategoryExplanation(Category.PERSONAL, Basis.GROUP))
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `dismissing the answer clears it`() =
        runTest {
            messages.messages.value = listOf(message())
            val viewModel = viewModel()

            viewModel.uiState.test {
                awaitItem()
                viewModel.onWhyThisCategory()
                viewModel.why.dismiss()

                assertThat(expectMostRecentItem().explanation).isNull()
                cancelAndIgnoreRemainingEvents()
            }
        }

    @Test
    fun `a store that cannot be read shows no answer and does not crash`() =
        runTest {
            messages.messages.value = listOf(message())
            labels.readFailure = IllegalStateException("not opened")
            val viewModel = viewModel()

            viewModel.uiState.test {
                awaitItem()
                viewModel.onWhyThisCategory()

                assertThat(viewModel.uiState.value.explanation).isNull()
                cancelAndIgnoreRemainingEvents()
            }
        }

    private fun label(
        id: Long,
        category: Category,
        reason: Reason,
    ) = MessageLabel(
        message = MessageRef(id, MessageKind.SMS),
        threadId = 7,
        sender = SenderBlockKey(SenderBlockKind.NUMBER, "9876500000"),
        classification = Classification(category, reason, 0.9f),
        classifierVersion = 1,
        classifiedAt = 1,
    )

    private fun viewModel(
        threadId: Long = 7,
        saved: Map<String, Contact> = emptyMap(),
    ) = ConversationViewModel(
        observeConversation =
            ObserveConversation(
                messages,
                FakeContactRepository(saved),
                labels,
                meta,
                UnconfinedTestDispatcher(),
            ),
        sendMessage = SendMessage(messages, gateway, RecipientGuard { true }) { NOW },
        retrySend = RetrySend(messages, gateway, FakeNotifier(), RecipientGuard { true }),
        downloadWaitingMms = DownloadWaitingMms(messages, { asked += it }) { NOW },
        blockSender = BlockSender(blocked, scheduled) { _, _ -> },
        blockImpact = { null },
        deleteMessages = DeleteMessages(messages, forgetNothing(messages)),
        markRead = MarkRead(messages),
        markConversationRead = MarkConversationRead(messages, FakeNotifier()),
        simRepository = sims,
        explainCategory = ExplainCategory(labels),
        pinConversation = PinConversation(meta) { NOW },
        scheduleMessage = ScheduleMessage(scheduled, alarms, RecipientGuard { true }, { NOW }) { _, _ -> },
        muteConversation = MuteConversation(meta),
        archiveConversation = ArchiveConversation(meta) { NOW },
        threadId = threadId,
    )

    private fun message(
        id: Long = 1,
        body: String = "See you at 7",
        box: MessageBox = MessageBox.INBOX,
        subscriptionId: Int = Message.UNKNOWN_SUBSCRIPTION,
    ) = Message(
        id = id,
        threadId = 7,
        address = "+919876500000",
        body = body,
        timestamp = SENT,
        box = box,
        isRead = true,
        subscriptionId = subscriptionId,
    )

    private companion object {
        /** 5 December 2026, 09:41 UTC. */
        const val SENT = 1_796_463_660_000L

        /** The clock `SendMessage` is given, so a sent row's time is predictable. */
        const val LATER = 1_796_490_000_000L + 3_600_000L

        const val NOW = 1_796_490_000_000L

        /** The `_id` of a row standing for a message not yet fetched. */
        const val WAITING_ROW = 11L

        val JIO = sim(id = 3, slot = 0, name = "Jio")
        val AIRTEL = sim(id = 8, slot = 1, name = "Airtel")

        private fun sim(
            id: Int,
            slot: Int,
            name: String,
        ) = Sim(subscriptionId = id, displayName = name, slotIndex = slot)
    }
}
