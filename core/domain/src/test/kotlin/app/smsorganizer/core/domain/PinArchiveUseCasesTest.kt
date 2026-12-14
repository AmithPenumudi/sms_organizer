package app.smsorganizer.core.domain

import app.smsorganizer.core.model.ConversationOrganisation
import app.smsorganizer.core.testing.FakeConversationMetaRepository
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

/** [PinConversation] and [ArchiveConversation] (step 2.5a): what each writes, and what neither touches. */
class PinArchiveUseCasesTest {
    private val meta = FakeConversationMetaRepository()
    private val pin = PinConversation(meta) { NOW }
    private val archive = ArchiveConversation(meta) { NOW }

    @Test
    fun `pinning records the date and unpinning clears it`() =
        runTest {
            pin(listOf(1, 2), pinned = true)
            assertThat(meta.organised.value[1]).isEqualTo(ConversationOrganisation(pinned = true, pinnedAt = NOW))
            assertThat(meta.organised.value[2]?.pinned).isTrue()

            pin(listOf(1), pinned = false)
            assertThat(meta.organised.value[1]).isEqualTo(ConversationOrganisation())
        }

    @Test
    fun `archiving records the date and un-archiving clears it`() =
        runTest {
            archive(listOf(1), archived = true)
            assertThat(meta.organised.value[1]).isEqualTo(ConversationOrganisation(archived = true, archivedAt = NOW))

            archive(listOf(1), archived = false)
            assertThat(meta.organised.value[1]).isEqualTo(ConversationOrganisation())
        }

    @Test
    fun `archiving keeps the pin, so undoing it puts the thread back pinned`() =
        runTest {
            pin(listOf(1), pinned = true)
            archive(listOf(1), archived = true)
            assertThat(meta.organised.value[1]?.pinned).isTrue()

            archive(listOf(1), archived = false)
            assertThat(meta.organised.value[1]).isEqualTo(ConversationOrganisation(pinned = true, pinnedAt = NOW))
        }

    @Test
    fun `pinning keeps the archive`() =
        runTest {
            archive(listOf(1), archived = true)
            pin(listOf(1), pinned = true)

            assertThat(meta.organised.value[1]?.archived).isTrue()
        }

    @Test
    fun `an empty selection writes nothing`() =
        runTest {
            pin(emptyList(), pinned = true)
            archive(emptyList(), archived = true)

            assertThat(meta.writes).isEmpty()
        }

    @Test
    fun `a write that fails is an error the caller sees`() =
        runTest {
            meta.writeFailure = IllegalStateException("not opened")

            assertThat(
                runCatching {
                    pin(listOf(1), pinned = true)
                }.exceptionOrNull(),
            ).isInstanceOf(IllegalStateException::class.java)
            assertThat(
                runCatching {
                    archive(listOf(1), archived = true)
                }.exceptionOrNull(),
            ).isInstanceOf(IllegalStateException::class.java)
        }

    private companion object {
        const val NOW = 1_700_000_000_000L
    }
}
