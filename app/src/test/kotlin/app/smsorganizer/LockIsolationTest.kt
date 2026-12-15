package app.smsorganizer

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.io.File

/**
 * **TC-LOCK-05c** (docs/07 §3.20, ADR-0027): *nothing that runs without a screen may consult the lock.*
 *
 * Receiving, storing, classifying and notifying a message, a scheduled send firing, auto-clean, the re-arm receivers, a
 * notification's Reply and Mark read, import and export -- none of them has a screen in front of it, and none of them
 * is
 * allowed to know whether the app is locked, because a locked app that dropped a message or let a scheduled one go late
 * would be breaking NFR-3 to protect a screen nobody is looking at.
 *
 * The test is a closed list: every Kotlin file of the app that **mentions the lock** is named here, and a file that is
 * not
 * named and mentions it fails the test. **It reads source text, not a call graph**: it proves no background class
 * *names*
 * the lock, not that none could reach it by another route -- which is why the gating mutants of docs/07 are also run
 * against
 * the behavioural tests of the receive, fire and worker paths, which this step did not change.
 */
class LockIsolationTest {
    private val root: File =
        generateSequence(File("").absoluteFile) { it.parentFile }
            .first { File(it, "settings.gradle.kts").exists() }

    /**
     * The names the lock goes by, as substrings: `AppLock` also catches `setAppLock`, `ChooseAppLock` and
     * `AppLockSettings`.
     */
    private val lockWords =
        Regex("AppLock|appLock|LockState|LockCapability|lockCapability|AppAuthenticator|keepSecure|LockSection")

    /** Every file that may mention the lock, and why. A path relative to the repository root. */
    private val allowed =
        mapOf(
            "core/model/src/main/kotlin/app/smsorganizer/core/model/AppLockSettings.kt" to "the value",
            "core/domain/src/main/kotlin/app/smsorganizer/core/domain/AppLock.kt" to "the state machine",
            "core/domain/src/main/kotlin/app/smsorganizer/core/domain/SettingsRepository.kt" to "the preference's port",
            "core/datastore/src/main/kotlin/app/smsorganizer/core/datastore/DataStoreSettingsRepository.kt" to
                "the preference's store",
            "core/testing/src/main/kotlin/app/smsorganizer/core/testing/FakeSettingsRepository.kt" to
                "the preference's fake",
            "feature/settings/src/main/kotlin/app/smsorganizer/feature/settings/LockSection.kt" to
                "the Settings section",
            "feature/settings/src/main/kotlin/app/smsorganizer/feature/settings/LockTestTags.kt" to
                "the Settings section's tags",
            "feature/settings/src/main/kotlin/app/smsorganizer/feature/settings/SettingsUiState.kt" to
                "the Settings state",
            "feature/settings/src/main/kotlin/app/smsorganizer/feature/settings/SettingsViewModel.kt" to
                "the Settings view model",
            "feature/settings/src/main/kotlin/app/smsorganizer/feature/settings/SettingsRoute.kt" to
                "the Settings route",
            "feature/settings/src/main/kotlin/app/smsorganizer/feature/settings/SettingsScreen.kt" to
                "the Settings screen",
            "app/src/main/kotlin/app/smsorganizer/AppContainer.kt" to "the composition root",
            "app/src/main/kotlin/app/smsorganizer/MainActivity.kt" to "the one activity that draws screens",
            "app/src/main/kotlin/app/smsorganizer/AppLockGate.kt" to "the gate",
            "app/src/main/kotlin/app/smsorganizer/AppAuthenticator.kt" to "the prompt",
            "app/src/main/kotlin/app/smsorganizer/navigation/SmsOrganizerNavHost.kt" to
                "hands Settings the capability check",
        )

    private fun sources(): List<File> =
        root
            .walkTopDown()
            .onEnter { it.name !in setOf("build", ".git", ".gradle", "test", "androidTest") }
            .filter { it.isFile && it.extension == "kt" && "/src/" in it.path }
            .toList()

    private fun File.relative() = relativeTo(root).path

    @Test
    fun `no file that runs without a screen mentions the lock -- TC-LOCK-05c`() {
        val offenders =
            sources()
                .filter { lockWords.containsMatchIn(it.readText()) }
                .map { it.relative() }
                .filter { it !in allowed }

        assertThat(offenders).isEmpty()
    }

    /** The list must not rot: every name in it exists, and every one of them really does mention the lock. */
    @Test
    fun `every file the list allows exists and mentions the lock`() {
        for (path in allowed.keys) {
            val file = File(root, path)
            assertThat(file.exists()).isTrue()
            assertThat(lockWords.containsMatchIn(file.readText())).isTrue()
        }
    }

    /** The scan has to be able to see what it guards, or it passes for the wrong reason. */
    @Test
    fun `the scan sees the receive path, the fire path, the workers and the notification actions`() {
        val seen = sources().map { it.relative() }

        for (
        guarded in
        listOf(
            "core/telephony/src/main/kotlin/app/smsorganizer/core/telephony/SmsDeliverReceiver.kt",
            "core/telephony/src/main/kotlin/app/smsorganizer/core/telephony/ScheduledSendReceiver.kt",
            "core/domain/src/main/kotlin/app/smsorganizer/core/domain/ProcessIncomingSms.kt",
            "core/domain/src/main/kotlin/app/smsorganizer/core/domain/FireScheduledMessage.kt",
            "core/notifications/src/main/kotlin/app/smsorganizer/core/notifications/NotificationActionReceiver.kt",
            "app/src/main/kotlin/app/smsorganizer/SmsOrganizerApp.kt",
        )
        ) {
            assertThat(seen).contains(guarded)
        }
        assertThat(seen.count { "/clean/" in it || "/scan/" in it || "/reconcile/" in it }).isAtLeast(3)
    }
}
