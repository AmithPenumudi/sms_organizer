package app.smsorganizer

import android.content.Context
import android.content.Intent
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * The intent a notification tap carries, and reading it back out (docs/03 §3.4:
 * a notification opens `Conversation(threadId)`).
 *
 * Two halves of one round trip, in one test class because a mismatch between
 * them -- a renamed extra, a thread id written as an `Int` -- is invisible
 * until a user taps a notification and lands on the inbox instead of the
 * conversation. ADR-0007 says why this is an explicit intent rather than a URI
 * deep link.
 */
@RunWith(RobolectricTestRunner::class)
class ConversationIntentTest {
    private val context: Context = RuntimeEnvironment.getApplication()

    @Test
    fun `the intent names this app's own activity and carries the thread`() {
        val intent = MainActivity.conversationIntent(context, threadId = 77L)

        // Explicit, per docs/02 §4.2: the component is set, so the tap cannot be
        // taken by anything else on the phone.
        assertThat(intent.component?.packageName).isEqualTo(context.packageName)
        assertThat(intent.component?.className).isEqualTo(MainActivity::class.java.name)
        assertThat(MainActivity.threadToOpen(intent)).isEqualTo(77L)
    }

    @Test
    fun `an ordinary launch asks for no conversation`() {
        val launch = Intent(Intent.ACTION_MAIN)

        // The same activity is the launcher and the SENDTO target, so most of
        // the intents it sees carry no thread at all and must leave the inbox
        // on screen.
        assertThat(MainActivity.threadToOpen(launch)).isNull()
    }

    @Test
    fun `no intent at all asks for no conversation`() {
        assertThat(MainActivity.threadToOpen(null)).isNull()
    }

    @Test
    fun `a notification about a scheduled message asks for the Scheduled screen, and no other intent does`() {
        assertThat(MainActivity.scheduledRequested(MainActivity.scheduledIntent(context))).isTrue()
        assertThat(MainActivity.scheduledRequested(MainActivity.conversationIntent(context, 7))).isFalse()
        assertThat(MainActivity.scheduledRequested(Intent(Intent.ACTION_MAIN))).isFalse()
        assertThat(MainActivity.scheduledRequested(null)).isFalse()
    }

    @Test
    fun `the Scheduled request is not a conversation request`() {
        assertThat(MainActivity.threadToOpen(MainActivity.scheduledIntent(context))).isNull()
    }
}
