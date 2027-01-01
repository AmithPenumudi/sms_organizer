package app.smsorganizer.core.domain

import app.smsorganizer.core.model.Message
import app.smsorganizer.core.model.MessageBox
import app.smsorganizer.core.model.ScheduledMessage
import app.smsorganizer.core.model.ScheduledState
import app.smsorganizer.core.testing.FakeAlarmScheduler
import app.smsorganizer.core.testing.FakeBlockedSenderRepository
import app.smsorganizer.core.testing.FakeContactRepository
import app.smsorganizer.core.testing.FakeMessageRepository
import app.smsorganizer.core.testing.FakeNotifier
import app.smsorganizer.core.testing.FakeScheduledMessageRepository
import app.smsorganizer.core.testing.FakeScheduledNotifier
import app.smsorganizer.core.testing.FakeSmsGateway
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

/**
 * **The enumeration** (step 2.19, ADR-0047): a blocked contact can never have a pending message, and **forbidding a
 * combination only works if every route into it is closed**. One case per route, each against the **real** guard over
 * the
 * block list (so the key is the app's own, not a hand-built one), each asserting both that the route was refused and
 * that
 * the forbidden state was **not reached**: no row, no revived row, nothing stored, nothing handed to the radio.
 *
 * The routes were found by grepping every writer, not by remembering them: `gateway.send` has two callers
 * ([SendMessage], [RetrySend]); `revive` has one ([SendScheduledNow]); `add` has one ([ScheduleMessage]); `block` has
 * one
 * (`BlockSender`, in `BlockSenderTest`). A route found later belongs here.
 */
class BlockedRecipientRoutesTest {
    private val blocked = FakeBlockedSenderRepository()
    private val failures = mutableListOf<String>()
    private val guard = BlockedRecipientGuard(blocked) { stage, _ -> failures += stage }
    private val repo = FakeScheduledMessageRepository()
    private val alarms = FakeAlarmScheduler()
    private val messages = FakeMessageRepository()
    private val gateway = FakeSmsGateway()
    private val send = SendMessage(messages, gateway, guard) { NOW }
    private val schedule = ScheduleMessage(repo, alarms, guard, { NOW }) { stage, _ -> failures += stage }
    private val problems =
        ScheduledProblems(FakeScheduledNotifier(), FakeNotifier(), FakeContactRepository()) { stage, _ ->
            failures +=
                stage
        }
    private val fire =
        FireScheduledMessage(repo, send, alarms, problems, DeleteWindow(), { NOW }) { stage, _ ->
            failures +=
                stage
        }
    private val sendNow = SendScheduledNow(repo, fire, problems, guard) { NOW }

    private fun blockAsha() = blocked.blockAddress(ASHA)

    private fun row(
        id: Long,
        state: ScheduledState,
        address: String = ASHA,
    ) {
        repo.rows[id] =
            ScheduledMessage(
                id = id,
                address = address,
                body = "happy birthday",
                subscriptionId = 1,
                fireAt = NOW - 1_000,
                state = state,
                createdAt = 1L,
            )
    }

    /** The forbidden state itself: a pending row to a blocked contact. */
    private fun forbiddenStateReached() =
        repo.rows.values.any { it.state == ScheduledState.PENDING && blocked.blocked.value.contains(keyOf(it.address)) }

    private fun keyOf(address: String) =
        app.smsorganizer.core.classifier.SenderParser
            .blockKey(address)

    // ---- R1: scheduling to a blocked contact ----

    @Test
    fun `R1 a blocked contact cannot be scheduled to, and no row or alarm is made`() =
        runTest {
            blockAsha()

            val outcome = runCatching { schedule.schedule(ASHA, "happy birthday", 1, NOW + 60_000) }

            assertThat(outcome.exceptionOrNull()).isInstanceOf(RecipientBlockedException::class.java)
            assertThat(repo.rows).isEmpty()
            assertThat(alarms.armed).isEmpty()
        }

    @Test
    fun `R1 control a contact who is not blocked is scheduled to as before`() =
        runTest {
            val id = schedule.schedule(ASHA, "happy birthday", 1, NOW + 60_000)

            assertThat(repo.rows.getValue(id!!).state).isEqualTo(ScheduledState.PENDING)
        }

    @Test
    fun `R1 the same person under another spelling of the number is blocked too`() =
        runTest {
            blockAsha()

            val outcome = runCatching { schedule.schedule("09876500000", "hi", 1, NOW + 60_000) }

            assertThat(outcome.exceptionOrNull()).isInstanceOf(RecipientBlockedException::class.java)
        }

    // ---- R3: reviving a message that did not go (D14 against D5) ----

    @Test
    fun `R3 a failed, missed or interrupted message to a blocked contact is not revived to pending`() =
        runTest {
            row(1, ScheduledState.FAILED)
            row(2, ScheduledState.MISSED)
            row(3, ScheduledState.INTERRUPTED)
            blockAsha()

            listOf(
                1L to ScheduledState.FAILED,
                2L to ScheduledState.MISSED,
                3L to ScheduledState.INTERRUPTED,
            ).forEach { (id, from) ->
                val outcome = runCatching { sendNow(id, from) }
                assertThat(outcome.exceptionOrNull()).isInstanceOf(RecipientBlockedException::class.java)
            }

            assertThat(repo.rows.getValue(1).state).isEqualTo(ScheduledState.FAILED)
            assertThat(repo.rows.getValue(2).state).isEqualTo(ScheduledState.MISSED)
            assertThat(repo.rows.getValue(3).state).isEqualTo(ScheduledState.INTERRUPTED)
            assertThat(forbiddenStateReached()).isFalse()
            assertThat(gateway.sent).isEmpty()
        }

    @Test
    fun `R3 control the same retry goes when the contact is not blocked`() =
        runTest {
            row(1, ScheduledState.FAILED)

            assertThat(sendNow(1, ScheduledState.FAILED)).isTrue()

            assertThat(gateway.sent).hasSize(1)
        }

    // ---- R4: sending (the composer, a forward, a reply, the call screen's quick reply) ----

    @Test
    fun `R4 a send to a blocked contact is refused before anything is stored or handed to the radio`() =
        runTest {
            blockAsha()

            val outcome = runCatching { send(ASHA, "hello", 1) }

            assertThat(outcome.exceptionOrNull()).isInstanceOf(RecipientBlockedException::class.java)
            assertThat(messages.sent).isEmpty()
            assertThat(gateway.sent).isEmpty()
        }

    @Test
    fun `R4 attempt, the call the scheduled fire uses, says so without throwing`() =
        runTest {
            blockAsha()

            assertThat(send.attempt(ASHA, "hello", 1)).isEqualTo(SendAttempt.BlockedRecipient)
            assertThat(messages.sent).isEmpty()
        }

    @Test
    fun `R4 a notification reply goes through the same guard`() =
        runTest {
            blockAsha()
            val reply = ReplyToConversation(send, MarkConversationRead(messages, FakeNotifier()))

            val outcome = runCatching { reply(THREAD, ASHA, "ok", 1) }

            assertThat(outcome.exceptionOrNull()).isInstanceOf(RecipientBlockedException::class.java)
            assertThat(messages.sent).isEmpty()
            assertThat(gateway.sent).isEmpty()
        }

    // ---- R5: the fire path, for a pending row that predates the rule ----

    @Test
    fun `R5 a pending message to a contact blocked since is not sent when it fires, and does not stay pending`() =
        runTest {
            row(1, ScheduledState.PENDING)
            blockAsha()

            assertThat(fire(1)).isEqualTo(FireOutcome.FAILED)

            assertThat(gateway.sent).isEmpty()
            assertThat(messages.sent).isEmpty()
            assertThat(repo.rows.getValue(1).state).isEqualTo(ScheduledState.FAILED)
            assertThat(forbiddenStateReached()).isFalse()
        }

    // ---- R6: RetrySend, which goes to the gateway directly ----

    @Test
    fun `R6 retrying a failed message to a blocked contact is refused and the row stays as it was`() =
        runTest {
            messages.rows[FAILED_ID] = failedMessage()
            blockAsha()
            val retry = RetrySend(messages, gateway, FakeNotifier(), guard) { NOW }

            val outcome = runCatching { retry(FAILED_ID) }

            assertThat(outcome.exceptionOrNull()).isInstanceOf(RecipientBlockedException::class.java)
            assertThat(gateway.sent).isEmpty()
            assertThat(messages.outcomes).isEmpty()
        }

    @Test
    fun `R6 control the same retry goes when the contact is not blocked`() =
        runTest {
            messages.rows[FAILED_ID] = failedMessage()

            RetrySend(messages, gateway, FakeNotifier(), guard) { NOW }(FAILED_ID)

            assertThat(gateway.sent).hasSize(1)
        }

    // ---- the guard's own failure: an unreadable block list fails OPEN, reported (ADR-0015) ----

    @Test
    fun `an unreadable block list does not stop a send, and is reported`() =
        runTest {
            blockAsha()
            blocked.lookupFailure = IllegalStateException("database unreadable")

            val stored = send(ASHA, "hello", 1)

            assertThat(stored).isNotNull()
            assertThat(failures).contains("isBlocked")
        }

    @Test
    fun `an unreadable block list does not stop a schedule either`() =
        runTest {
            blocked.lookupFailure = IllegalStateException("database unreadable")

            val id = schedule.schedule(ASHA, "hello", 1, NOW + 60_000)

            assertThat(id).isNotNull()
            assertThat(failures).contains("isBlocked")
        }

    private fun failedMessage() =
        Message(
            id = FAILED_ID,
            threadId = THREAD,
            address = ASHA,
            body = "On my way",
            timestamp = 1_700_000_000_000L,
            box = MessageBox.FAILED,
            isRead = true,
            subscriptionId = 2,
        )

    private companion object {
        const val NOW = 1_700_000_000_000L
        const val ASHA = "+919876500000"
        const val THREAD = 500L
        const val FAILED_ID = 42L
    }
}
