package app.smsorganizer

import android.content.ContentValues
import android.content.pm.PackageManager
import android.content.pm.PermissionInfo
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.Telephony
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.smsorganizer.core.classifier.SenderParser
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.runner.RunWith

/**
 * What the inbox makes of a thread shaped like one seen on a real phone (docs/07 §3.6, TC-READ-07 and ADR-0029/0030), read through
 * the app's own `ObserveInbox` against the emulator's real Telephony provider. **Synthetic data only**: the agent is invented.
 *
 * The shape: a thread whose CANONICAL ADDRESS is the unpadded base32 of the whole agent URI, over an MMS whose `addr` row holds
 * the plain URI, with a readable text part and a blank provider snippet. It is written by the raw provider API as the default
 * app, the way another messaging app writes it.
 *
 * Two of these assertions are **expected to fail until ADR-0030's decoder is on the branch** (they are the defect); the third
 * holds today and is here so that a later change cannot break it quietly:
 *
 * - [theRowIsNamedForTheAgentNotForItsEncodedAddress]: red without the decoder (the row heading is the base32 string).
 * - [theEncodedThreadIsTheSameSenderAsThePlainAddress]: red without the decoder (the sender key is the encoded string's).
 * - [thePreviewIsTheTextPartWhenTheProviderLeftTheSnippetBlank]: green on `main` already (#84's fallback).
 */
@RunWith(AndroidJUnit4::class)
class InboxShapesTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val container get() = (context.applicationContext as SmsOrganizerApp).container

    /**
     * Leaves the device as it found it, in the order `DefaultSmsRoleTest` documents: with NO role held, the app's runtime
     * permissions are granted (so they carry no role flag), then the role is taken. Losing it afterwards revokes nothing, so the
     * process this test runs in is not killed, and the next test finds no role held.
     */
    @get:Rule
    val deviceState =
        object : ExternalResource() {
            override fun before() {
                shell("cmd role remove-role-holder $ROLE_SMS ${context.packageName}")
                dangerousPermissions().forEach { shell("pm grant ${context.packageName} $it") }
                shell("cmd role add-role-holder $ROLE_SMS ${context.packageName}")
                check(container.defaultSmsApp.isDefaultSmsApp()) { "the app does not hold the SMS role" }
            }

            override fun after() {
                shell("cmd role remove-role-holder $ROLE_SMS ${context.packageName}")
            }
        }

    private fun row(): app.smsorganizer.core.model.ConversationSummary {
        val thread = Telephony.Threads.getOrCreateThreadId(context, setOf(ENCODED))
        val resolver = context.contentResolver
        val mms =
            resolver.insert(
                Uri.parse("content://mms"),
                ContentValues().apply {
                    put("thread_id", thread)
                    put("date", 1_700_000_300L)
                    put("msg_box", 1)
                    put("m_type", 132)
                    put("read", 0)
                    put("seen", 0)
                    put("ct_t", "application/vnd.wap.multipart.related")
                    put("m_id", "shape-test-$thread")
                },
            )
        val id = mms!!.lastPathSegment!!
        resolver.insert(
            Uri.parse("content://mms/$id/addr"),
            ContentValues().apply {
                put("address", AGENT)
                put("type", 137)
                put("charset", 106)
            },
        )
        resolver.insert(
            Uri.parse("content://mms/$id/part"),
            ContentValues().apply {
                put("mid", id.toLong())
                put("ct", "text/plain")
                put("chset", 106)
                put("text", TEXT)
            },
        )
        return runBlocking {
            withTimeout(30_000) { container.observeInbox().first { list -> list.any { it.threadId == thread } } }
        }.first { it.threadId == thread }
    }

    @Test
    fun theRowIsNamedForTheAgentNotForItsEncodedAddress() {
        val row = row()
        assertThat(row.displayName).isNotEqualTo(ENCODED)
        assertThat(row.displayName).isEqualTo("Acme Parcel")
    }

    @Test
    fun theEncodedThreadIsTheSameSenderAsThePlainAddress() {
        assertThat(row().sender).isEqualTo(SenderParser.blockKey(AGENT))
    }

    @Test
    fun thePreviewIsTheTextPartWhenTheProviderLeftTheSnippetBlank() {
        assertThat(row().snippet).isEqualTo(TEXT)
    }

    private fun dangerousPermissions(): List<String> {
        val pm = context.packageManager
        return pm
            .getPackageInfo(context.packageName, PackageManager.GET_PERMISSIONS)
            .requestedPermissions
            .orEmpty()
            .filter {
                runCatching { pm.getPermissionInfo(it, 0) }.getOrNull()?.protection ==
                    PermissionInfo.PROTECTION_DANGEROUS
            }
    }

    private fun shell(command: String): String =
        ParcelFileDescriptor
            .AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand(command))
            .bufferedReader()
            .use { it.readText() }

    private companion object {
        const val ROLE_SMS = "android.app.role.SMS"

        /** An invented agent, shaped like the real ones (`<name>_<id with a digit>_agent@rbm.goog`). */
        const val AGENT = "acme_parcel_x1y2z3_agent@rbm.goog"

        /** The unpadded base32 of [AGENT] as the thread's canonical address holds it (RFC 4648, upper case). */
        const val ENCODED = "MFRW2ZK7OBQXEY3FNRPXQMLZGJ5DGX3BM5SW45CAOJRG2LTHN5XWO"
        const val TEXT = "synthetic alert text"
    }
}
