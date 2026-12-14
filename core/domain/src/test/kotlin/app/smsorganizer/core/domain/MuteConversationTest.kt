package app.smsorganizer.core.domain

import app.smsorganizer.core.model.ConversationOrganisation
import app.smsorganizer.core.testing.FakeConversationMetaRepository
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test

/** [MuteConversation] (step 2.5b): what it writes, and what it leaves alone. */
class MuteConversationTest {
    private val meta = FakeConversationMetaRepository()
    private val mute = MuteConversation(meta)

    @Test
    fun `muting and unmuting write the thread`() =
        runTest {
            mute(listOf(1, 2), muted = true)
            assertThat(meta.organised.value[1]?.muted).isTrue()
            assertThat(meta.organised.value[2]?.muted).isTrue()

            mute(listOf(1), muted = false)
            assertThat(meta.organised.value[1]?.muted).isFalse()
            assertThat(meta.organised.value[2]?.muted).isTrue()
        }

    @Test
    fun `it leaves the pin and the archive alone`() =
        runTest {
            meta.organised.value =
                mapOf(1L to ConversationOrganisation(pinned = true, pinnedAt = 5, archived = true, archivedAt = 6))

            mute(listOf(1), muted = true)

            assertThat(meta.organised.value[1]).isEqualTo(ConversationOrganisation(true, 5, true, 6, muted = true))
        }

    @Test
    fun `an empty selection writes nothing`() =
        runTest {
            mute(emptyList(), muted = true)

            assertThat(meta.writes).isEmpty()
        }

    @Test
    fun `a write that fails is an error the caller sees`() =
        runTest {
            meta.writeFailure = IllegalStateException("not opened")

            assertThat(runCatching { mute(listOf(1), muted = true) }.exceptionOrNull())
                .isInstanceOf(IllegalStateException::class.java)
        }
}
