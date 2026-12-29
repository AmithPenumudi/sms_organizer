package app.smsorganizer.core.domain

import app.smsorganizer.core.model.SenderBlockKey
import app.smsorganizer.core.model.SenderBlockKind
import com.google.common.truth.Truth.assertThat
import org.junit.jupiter.api.Test

/** The senders whose delete is waiting out its undo window (step 2.18). */
class DeleteWindowTest {
    private val window = DeleteWindow()
    private val asha = SenderBlockKey(SenderBlockKind.NUMBER, "9876500000")
    private val ravi = SenderBlockKey(SenderBlockKind.NUMBER, "9876500001")

    @Test
    fun `a held sender is held under any spelling of their number, and nobody else is`() {
        window.hold(listOf(asha))

        // The app's own notion of "the same sender" (`SenderParser.blockKey`): country code, spaces and punctuation
        // do not
        // make a second person.
        assertThat(window.isHeld("+919876500000")).isTrue()
        assertThat(window.isHeld("+91 98765 00000")).isTrue()
        assertThat(window.isHeld("09876500000")).isTrue()
        assertThat(window.isHeld("+919876500001")).isFalse()
    }

    @Test
    fun `nothing is held until something is`() {
        assertThat(window.isHeld("+919876500000")).isFalse()
    }

    @Test
    fun `releasing frees the sender`() {
        window.hold(listOf(asha, ravi))

        window.release(listOf(asha))

        assertThat(window.isHeld("+919876500000")).isFalse()
        assertThat(window.isHeld("+919876500001")).isTrue()
    }

    /** Two holds of one sender must not release each other: a second window closing is not the first ending. */
    @Test
    fun `holds are counted, so one release does not free a sender held twice`() {
        window.hold(listOf(asha))
        window.hold(listOf(asha))

        window.release(listOf(asha))
        assertThat(window.isHeld("+919876500000")).isTrue()

        window.release(listOf(asha))
        assertThat(window.isHeld("+919876500000")).isFalse()
    }

    @Test
    fun `releasing what was never held is harmless`() {
        window.release(listOf(asha))

        assertThat(window.isHeld("+919876500000")).isFalse()
    }
}
