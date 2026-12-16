package app.smsorganizer.core.domain

import app.smsorganizer.core.classifier.CLASSIFIER_VERSION
import app.smsorganizer.core.model.LabelRef
import app.smsorganizer.core.model.Message
import app.smsorganizer.core.model.MessageBox
import app.smsorganizer.core.model.MessageKind
import app.smsorganizer.core.model.MessageRef
import app.smsorganizer.core.model.ScanState
import app.smsorganizer.core.testing.FakeLabelMaintenance
import app.smsorganizer.core.testing.FakeLabelRebuild
import app.smsorganizer.core.testing.FakeMessageRepository
import app.smsorganizer.core.testing.FakeScanStateRepository
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

/**
 * `RebuildAfterRestore` (step 2.8f, ADR-0034, TC-SCAN-10 onward): the provider's messages are no longer the ones the
 * labels were
 * made for, and the scan must start again. The cases are the **shapes a restore and its look-alikes take**: ids that
 * continue
 * above (every label orphaned), ids that are reused (labels that now describe *other* messages: not orphans, wrong), a
 * user who
 * deleted everything, a provider that lies, and the majority boundary both sides. Every id is synthetic.
 */
class RebuildAfterRestoreTest {
    private val messages = FakeMessageRepository()
    private val maintenance = FakeLabelMaintenance()
    private val state = FakeScanStateRepository(ScanState(100, 100, CLASSIFIER_VERSION, completedAt = 5))
    private val rebuild = FakeLabelRebuild()

    private fun check() = RebuildAfterRestore(messages, maintenance, state, rebuild)

    /** Labels for SMS ids 1..[count], each filed under thread `id` (so identity is checkable by thread). */
    private fun labelled(count: Int) {
        maintenance.labels += (1L..count).map { LabelRef(MessageRef(it, MessageKind.SMS), threadId = it) }
    }

    /** The provider's message [id] in [thread]. */
    private fun provider(
        id: Long,
        thread: Long,
        kind: MessageKind = MessageKind.SMS,
    ) = Message(
        id = id,
        threadId = thread,
        address = "AX-HDFCBK-T",
        body = "Rs 5 debited",
        timestamp = id,
        box = MessageBox.INBOX,
        isRead = true,
        kind = kind,
    )

    private fun providerMatches(count: Int) {
        messages.pageable += (1L..count).map { provider(it, thread = it) }
    }

    // ---- TC-SCAN-10: a restore is detected, in both of its shapes ----

    /** Ids that continue above: every old label's message is gone, new messages carry other ids. */
    @Test
    fun `labels whose messages are all gone, with the provider full of others, are a restore`() =
        runTest {
            labelled(10)
            messages.pageable += (1_001L..1_010L).map { provider(it, thread = it) }

            val result = check()()

            assertThat(result.outcome).isEqualTo(RebuildAfterRestore.Outcome.REBUILT)
            assertThat(result.wrong).isEqualTo(10)
            assertThat(rebuild.calls).containsExactly(CLASSIFIER_VERSION)
        }

    /**
     * Ids that are reused: label 5 now describes a *different* message with id 5. `existingIds` would say it is there;
     * only the
     * thread gives it away. This is the case orphan-counting cannot see.
     */
    @Test
    fun `labels whose ids are reused by other messages are a restore, though every id is still there`() =
        runTest {
            labelled(10)
            messages.pageable += (1L..10L).map { provider(it, thread = it + 500) }

            val result = check()()

            assertThat(result.outcome).isEqualTo(RebuildAfterRestore.Outcome.REBUILT)
            assertThat(messages.existenceQueries).isEmpty()
            assertThat(rebuild.calls).hasSize(1)
        }

    // ---- TC-SCAN-11: what is not a restore ----

    @Test
    fun `labels that all match their messages are left alone`() =
        runTest {
            labelled(10)
            providerMatches(10)

            val result = check()()

            assertThat(result.outcome).isEqualTo(RebuildAfterRestore.Outcome.NOT_NEEDED)
            assertThat(result.wrong).isEqualTo(0)
            assertThat(rebuild.calls).isEmpty()
        }

    /** A user who deleted everything has an empty provider: nothing to rebuild from, and nothing deleted. */
    @Test
    fun `an empty provider is not a restore`() =
        runTest {
            labelled(10)

            val result = check()()

            assertThat(result.outcome).isEqualTo(RebuildAfterRestore.Outcome.PROVIDER_NOT_ALIVE)
            assertThat(rebuild.calls).isEmpty()
            assertThat(maintenance.labels).hasSize(10)
        }

    /** A table that counts rows and returns none is not telling the truth. */
    @Test
    fun `a provider that counts rows and returns none is not alive`() =
        runTest {
            labelled(10)
            messages.pageable += (1L..3L).map { provider(it, thread = it + 500) }
            messages.pageEmpty = true

            val result = check()()

            assertThat(result.outcome).isEqualTo(RebuildAfterRestore.Outcome.PROVIDER_NOT_ALIVE)
            assertThat(rebuild.calls).isEmpty()
        }

    /** Every failure is an exception and ends the run with nothing deleted. */
    @Test
    fun `a provider that cannot be read ends the run and deletes nothing`() =
        runTest {
            labelled(10)
            providerMatches(10)
            messages.threadIdsFailure = SecurityException("no role")

            val thrown = runCatching { check()() }

            assertThat(thrown.exceptionOrNull()).isInstanceOf(SecurityException::class.java)
            assertThat(rebuild.calls).isEmpty()
            assertThat(maintenance.labels).hasSize(10)
        }

    /**
     * Nothing to compare is not a provider problem: an empty provider with no labels is "not needed", and asks nothing.
     */
    @Test
    fun `no labels and an empty provider is not needed, and the provider is not asked`() =
        runTest {
            val result = check()()

            assertThat(result.outcome).isEqualTo(RebuildAfterRestore.Outcome.NOT_NEEDED)
            assertThat(messages.pageCalls).isEmpty()
        }

    @Test
    fun `no labels is nothing to check`() =
        runTest {
            providerMatches(5)

            val result = check()()

            assertThat(result.outcome).isEqualTo(RebuildAfterRestore.Outcome.NOT_NEEDED)
            assertThat(messages.threadIdQueries).isEmpty()
        }

    /** A scan that is not complete and current is going to run anyway: labels from before it are not judged. */
    @Test
    fun `no complete scan, or one from older rules, is not checked`() =
        runTest {
            labelled(10)
            messages.pageable += (1L..10L).map { provider(it, thread = it + 500) }

            for (
            current in
            listOf(
                null,
                ScanState(100, 100, CLASSIFIER_VERSION, completedAt = null),
                ScanState(100, 100, CLASSIFIER_VERSION - 1, completedAt = 5),
            )
            ) {
                state.current = current

                assertThat(check()().outcome).isEqualTo(RebuildAfterRestore.Outcome.NOT_NEEDED)
            }
            assertThat(rebuild.calls).isEmpty()
        }

    // ---- TC-SCAN-12: the majority, both sides; and a sample that cannot judge ----

    /** Exactly half is not a majority; one more is. The same simple majority ADR-0019 uses. */
    @Test
    fun `exactly half wrong is not a restore, and one more is`() =
        runTest {
            labelled(10)
            // 5 of 10 wrong.
            messages.pageable += (1L..10L).map { provider(it, thread = if (it <= 5) it + 500 else it) }
            assertThat(check()().outcome).isEqualTo(RebuildAfterRestore.Outcome.NOT_NEEDED)
            assertThat(rebuild.calls).isEmpty()

            // 6 of 10 wrong.
            messages.pageable.clear()
            messages.pageable += (1L..10L).map { provider(it, thread = if (it <= 6) it + 500 else it) }
            assertThat(check()().outcome).isEqualTo(RebuildAfterRestore.Outcome.REBUILT)
        }

    /** A sample whose every thread is "not filed" says nothing: it must not read as agreement or as disagreement. */
    @Test
    fun `a sample with nothing to judge does nothing`() =
        runTest {
            labelled(10)
            messages.pageable += (1L..10L).map { provider(it, thread = 0) }

            val result = check()()

            assertThat(result.outcome).isEqualTo(RebuildAfterRestore.Outcome.NOT_NEEDED)
            assertThat(result.unknown).isEqualTo(10)
            assertThat(rebuild.calls).isEmpty()
        }

    /**
     * Unknown rows are left out of the count, not counted as agreement: 1 wrong of 2 judged is half, 2 of 3 is more.
     */
    @Test
    fun `rows that are not filed are excluded from the majority and not counted as agreeing`() =
        runTest {
            labelled(6)
            messages.pageable +=
                listOf(
                    provider(1, thread = 501), // wrong
                    provider(2, thread = 502), // wrong
                    provider(3, thread = 3), // agrees
                    provider(4, thread = 0), // unknown
                    provider(5, thread = 0), // unknown
                    provider(6, thread = 0), // unknown
                )

            val result = check()()

            assertThat(result.unknown).isEqualTo(3)
            assertThat(result.wrong).isEqualTo(2)
            assertThat(result.outcome).isEqualTo(RebuildAfterRestore.Outcome.REBUILT)
        }

    // ---- TC-SCAN-13: bounded, both tables, and it terminates ----

    /** The sample is the lowest ids, [RebuildAfterRestore.SAMPLE] per table, asked in one bounded read per table. */
    @Test
    fun `the sample is bounded and asked in one read per table`() =
        runTest {
            labelled(RebuildAfterRestore.SAMPLE + 50)
            providerMatches(RebuildAfterRestore.SAMPLE + 50)

            check()()

            val asked = messages.threadIdQueries.single()
            assertThat(asked.first).isEqualTo(MessageKind.SMS)
            assertThat(asked.second).hasSize(RebuildAfterRestore.SAMPLE)
            assertThat(asked.second).containsExactlyElementsIn((1L..RebuildAfterRestore.SAMPLE).toList())
        }

    @Test
    fun `both tables are sampled and MMS labels count`() =
        runTest {
            maintenance.labels += (1L..4L).map { LabelRef(MessageRef(it, MessageKind.MMS), threadId = it) }
            messages.pageable += (1L..4L).map { provider(it, thread = it + 500, kind = MessageKind.MMS) }

            val result = check()()

            assertThat(result.outcome).isEqualTo(RebuildAfterRestore.Outcome.REBUILT)
            assertThat(messages.threadIdQueries.map { it.first }).containsExactly(MessageKind.MMS)
        }

    /** After a rebuild the labels match by construction, so the next run reads zero wrong: it cannot re-trigger. */
    @Test
    fun `a second run after the labels are rebuilt does not trigger again`() =
        runTest {
            labelled(10)
            messages.pageable += (1L..10L).map { provider(it, thread = it + 500) }
            assertThat(check()().outcome).isEqualTo(RebuildAfterRestore.Outcome.REBUILT)

            // The scan has run: labels now carry the provider's threads.
            maintenance.labels.clear()
            maintenance.labels += (1L..10L).map { LabelRef(MessageRef(it, MessageKind.SMS), threadId = it + 500) }

            assertThat(check()().outcome).isEqualTo(RebuildAfterRestore.Outcome.NOT_NEEDED)
            assertThat(rebuild.calls).hasSize(1)
        }

    // ---- TC-SCAN-14: the rebuild is all or nothing ----

    @Test
    fun `a rebuild that fails leaves the run failed and the labels as they were`() =
        runTest {
            labelled(10)
            messages.pageable += (1L..10L).map { provider(it, thread = it + 500) }
            rebuild.failure = IllegalStateException("database is locked")

            val thrown = runCatching { check()() }

            assertThat(thrown.exceptionOrNull()).hasMessageThat().isEqualTo("database is locked")
            assertThat(maintenance.labels).hasSize(10)
            assertThat(state.saved).isEmpty()
        }
}
