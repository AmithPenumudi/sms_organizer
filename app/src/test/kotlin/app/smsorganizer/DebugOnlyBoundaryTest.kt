package app.smsorganizer

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.io.File

/**
 * **TC-SIM-08** (docs/07 §3.8, step 2.8g, ADR-0035): the SMS injector is **debug-only**. It can put a fake message into
 * the inbox
 * of whatever phone runs it, and the owner runs debug builds on a daily phone with their real messages, so it must not
 * be
 * reachable from any other build.
 *
 * **What this test is, and is not:** it reads **source text**, not a call graph or a built APK. It proves no file of a
 * source set
 * that is *not* the debug one **names** the injector, its PDU builder, its package or its log tag, and that the debug
 * source set
 * declares no component. The built-APK half is `tools/check-no-debug-tools.py`, run by the build after
 * `assembleBenchmark` and
 * `assembleRelease`; this test and that check cover each other's blind spots (source text cannot see a generated file,
 * the
 * APK check cannot see a source file that is simply not compiled).
 */
class DebugOnlyBoundaryTest {
    private val root: File =
        generateSequence(File("").absoluteFile) { it.parentFile }
            .first { File(it, "settings.gradle.kts").exists() }

    /** Every name the injector goes by. A source set that is not `debug` must not contain any of them. */
    private val needles =
        listOf("SimulateIncomingSms", "SmsDeliverPdu", "app.smsorganizer.debug", "SmsOrg/SimulateIncoming")

    /** The source sets that ship in a build other than debug, in any module. */
    private val shipping = setOf("main", "benchmark", "noBenchmarkData", "release")

    private fun files(): List<File> =
        root
            .walkTopDown()
            .onEnter { it.name !in setOf("build", ".git", ".gradle", ".idea") }
            .filter { it.isFile && it.extension in setOf("kt", "kts", "xml", "pro", "java") }
            .toList()

    private fun File.sourceSet(): String? =
        relativeTo(root)
            .path
            .split(File.separatorChar)
            .let { parts -> parts.indexOf("src").takeIf { it >= 0 }?.let { parts.getOrNull(it + 1) } }

    @Test
    fun `no source set that ships names the debug-only injector`() {
        val offenders =
            files()
                .filter { it.sourceSet() in shipping }
                .filter { file -> needles.any { it in file.readText() } }
                .map { it.relativeTo(root).path }

        assertThat(offenders).isEmpty()
    }

    /**
     * The scan must be able to see something, or an empty list means nothing: the debug source set is where the
     * injector is.
     */
    @Test
    fun `the scan sees the injector where it lives`() {
        val debug = files().filter { it.sourceSet() == "debug" }

        assertThat(debug.map { it.name }).containsAtLeast("SimulateIncomingSms.kt", "SmsDeliverPdu.kt")
        assertThat(files().count { it.sourceSet() in shipping }).isGreaterThan(100)
    }

    /** No component for the injector: a manifest in the debug source set would be where one is declared. */
    @Test
    fun `the debug source set declares no manifest and so no component`() {
        assertThat(File(root, "app/src/debug/AndroidManifest.xml").exists()).isFalse()
    }
}
