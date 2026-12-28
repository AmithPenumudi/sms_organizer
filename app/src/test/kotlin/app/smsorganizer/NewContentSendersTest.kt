package app.smsorganizer

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.io.File

/**
 * TC-LOCK-07/08 (ADR-0049): **every file that can send is named here, with why it needs no unlock or where it asks
 * for one.** A new way to send fails this test until someone decides which it is. Like `LockIsolationTest` it reads
 * source text, not a call graph.
 */
class NewContentSendersTest {
    private val root: File =
        generateSequence(File("").absoluteFile) { it.parentFile }
            .first { File(it, "settings.gradle.kts").exists() }

    /** A call to one of the send use cases, or to the radio gateway. */
    private val sends =
        Regex(
            """\b(sendMessage|replyToConversation|retrySend|sendScheduledNow|fireScheduledMessage|send)\(""" +
                """|gateway\.send\(""",
        )

    private val domain = "core/domain/src/main/kotlin/app/smsorganizer/core/domain"
    private val telephony = "core/telephony/src/main/kotlin/app/smsorganizer/core/telephony"

    private val asksFirst =
        mapOf(
            "core/notifications/src/main/kotlin/app/smsorganizer/core/notifications/NotificationActionReceiver.kt" to
                "Reply asks; the two Retry actions re-send approved words",
            "$telephony/HeadlessSmsSendService.kt" to "the call screen's quick reply asks",
        )

    private val noAskNeeded =
        mapOf(
            "$domain/SendMessage.kt" to "the shared path; guarding here would stop the exempt retries",
            "$domain/RetrySend.kt" to "re-sends approved words",
            "$domain/FireScheduledMessage.kt" to "sends what was approved when it was scheduled",
            "$domain/SendScheduledNow.kt" to "re-sends a scheduled message",
            "$domain/RearmScheduledMessages.kt" to "fires what was already scheduled",
            "$domain/ReplyToConversation.kt" to "reached only from the Reply that asked",
            "$telephony/ScheduledSendReceiver.kt" to "the alarm for an already approved message",
            "$telephony/SmsSender.kt" to "the radio itself",
            "feature/compose/src/main/kotlin/app/smsorganizer/feature/compose/ComposeViewModel.kt" to
                "a screen, behind the lock",
            "feature/conversation/src/main/kotlin/app/smsorganizer/feature/conversation/ConversationViewModel.kt" to
                "a screen, behind the lock",
            "feature/inbox/src/main/kotlin/app/smsorganizer/feature/inbox/ScheduledViewModel.kt" to
                "a screen, behind the lock",
        )

    private fun sendingFiles(): List<String> =
        root
            .walkTopDown()
            .onEnter { it.name !in setOf("build", ".git", ".gradle", "test", "androidTest", "testDebug") }
            .filter { it.isFile && it.extension == "kt" && "/src/main/" in it.path && "/core/testing/" !in it.path }
            .filter { file ->
                file
                    .readLines()
                    .filterNot { it.trim().startsWith("*") || it.trim().startsWith("//") || " fun " in it }
                    .any(sends::containsMatchIn)
            }.map { it.relativeTo(root).path }
            .toList()

    @Test
    fun `every file that sends is accounted for`() {
        assertThat(sendingFiles()).containsExactlyElementsIn(asksFirst.keys + noAskNeeded.keys)
    }

    @Test
    fun `the paths that compose new content from outside the screens ask before they send`() {
        for (path in asksFirst.keys) {
            assertThat(File(root, path).readText()).contains("refuseComposeWhileLocked(")
        }
    }
}
