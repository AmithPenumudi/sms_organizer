package app.smsorganizer.core.datastore

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringSetPreferencesKey
import app.smsorganizer.core.model.MessageChannelId
import app.smsorganizer.core.model.ThemePreference
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.job
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

/**
 * **TC-NOTIF-06 to TC-NOTIF-09** (FR-S12, step 2.10): the per-channel switches in a real DataStore
 * over a real file, what survives a restart, and what an unreadable one comes to.
 *
 * Through `settingsDataStore`, never a `PreferenceDataStoreFactory.create` of this test's own:
 * that was how 1.8's corruption handler came to be untested the first time it was written
 * (`DataStoreSettingsRepository`).
 */
class NotificationChannelStoreTest {
    @get:Rule
    val directory = TemporaryFolder()

    @Test
    fun `a fresh store has nothing switched off -- TC-NOTIF-06`() =
        runTest {
            val store = open(file())

            assertThat(store.repository.disabledChannels.first()).isEmpty()

            store.close()
        }

    @Test
    fun `a channel switched off survives a restart -- TC-NOTIF-06`() =
        runTest {
            val file = file()
            val before = open(file)
            before.repository.setChannelEnabled(MessageChannelId.PROMOTIONAL, enabled = false)
            before.close()

            val after = open(file)

            assertThat(after.repository.disabledChannels.first()).containsExactly(MessageChannelId.PROMOTIONAL)
            after.close()
        }

    @Test
    fun `switching one back on removes it and leaves the rest alone -- TC-NOTIF-06`() =
        runTest {
            val store = open(file())
            store.repository.setChannelEnabled(MessageChannelId.PROMOTIONAL, enabled = false)
            store.repository.setChannelEnabled(MessageChannelId.OTP, enabled = false)

            store.repository.setChannelEnabled(MessageChannelId.PROMOTIONAL, enabled = true)

            assertThat(store.repository.disabledChannels.first()).containsExactly(MessageChannelId.OTP)
            store.close()
        }

    /**
     * **TC-NOTIF-07**: stored by [MessageChannelId.name], never by ordinal, so that adding a
     * channel or reordering the enum cannot silently turn one user's choice into another -- the
     * rule 1.8 set for the theme.
     */
    @Test
    fun `the channel is stored by name, not by ordinal -- TC-NOTIF-07`() =
        runTest {
            val store = open(file())

            store.repository.setChannelEnabled(MessageChannelId.TRANSACTIONAL, enabled = false)

            assertThat(store.raw()[DISABLED]).containsExactly("TRANSACTIONAL")
            store.close()
        }

    /**
     * **TC-NOTIF-08**: a name no entry answers to is what a downgrade from a version that added a
     * channel leaves behind. It is dropped, not fatal -- and it is **left in the file**, so
     * upgrading again restores the choice rather than having quietly discarded it.
     */
    @Test
    fun `a stored name this version does not know is dropped, and kept on disk -- TC-NOTIF-08`() =
        runTest {
            val store = open(file())
            store.writeRaw(setOf("PROMOTIONAL", "CARRIER_ALERTS_FROM_THE_FUTURE"))

            assertThat(store.repository.disabledChannels.first())
                .containsExactly(MessageChannelId.PROMOTIONAL)

            // Still on disk: nothing in the read path rewrites the file.
            assertThat(store.raw()[DISABLED]).contains("CARRIER_ALERTS_FROM_THE_FUTURE")
            store.close()
        }

    @Test
    fun `the switches and the other preferences do not disturb each other`() =
        runTest {
            val store = open(file())

            store.repository.setTheme(ThemePreference.DARK)
            store.repository.setChannelEnabled(MessageChannelId.PERSONAL, enabled = false)
            store.repository.setMaskOtpDuringCall(true)

            assertThat(store.repository.theme.first()).isEqualTo(ThemePreference.DARK)
            assertThat(store.repository.disabledChannels.first()).containsExactly(MessageChannelId.PERSONAL)
            assertThat(store.repository.maskOtpDuringCall.first()).isTrue()
            store.close()
        }

    /**
     * **TC-NOTIF-09**, the fail-open direction at the storage layer (docs/10 §4.6). A file that
     * cannot be read means nothing is switched off, so every channel notifies: the one thing worse
     * than an unwanted notification is a message the user was never told about (ADR-0041). This is
     * the opposite of the app lock, whose unreadable file reads as ON, and the two are different
     * for the reason ADR-0027 gives.
     */
    @Test
    fun `a file that cannot be read means nothing is switched off -- TC-NOTIF-09`() =
        runTest {
            val repository = DataStoreSettingsRepository(FailingDataStore(IOException("disk")))

            assertThat(repository.disabledChannels.first()).isEmpty()
        }

    @Test
    fun `anything that is not an IO failure still comes out of the flow -- TC-NOTIF-09`() =
        runTest {
            val repository = DataStoreSettingsRepository(FailingDataStore(IllegalStateException("bug")))

            val failure = runCatching { repository.disabledChannels.first() }.exceptionOrNull()

            assertThat(failure).isInstanceOf(IllegalStateException::class.java)
        }

    @Test
    fun `a corrupt file is replaced and reads as nothing switched off -- TC-NOTIF-09`() =
        runTest {
            val file = file()
            file.parentFile?.mkdirs()
            file.writeBytes("this is not a preferences file".toByteArray())
            val store = open(file)

            assertThat(store.repository.disabledChannels.first()).isEmpty()

            store.close()
        }

    private class FailingDataStore(
        private val failure: Throwable,
    ) : DataStore<Preferences> {
        override val data: Flow<Preferences> = flow { throw failure }

        override suspend fun updateData(transform: suspend (Preferences) -> Preferences): Preferences =
            throw UnsupportedOperationException("this store only fails to read")
    }

    private fun file(name: String = "settings") = File(directory.root, "$name.preferences_pb")

    private fun open(file: File): OpenStore {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val dataStore = settingsDataStore(scope = scope, produceFile = { file })
        return OpenStore(DataStoreSettingsRepository(dataStore), dataStore, scope)
    }

    private class OpenStore(
        val repository: DataStoreSettingsRepository,
        private val dataStore: DataStore<Preferences>,
        private val scope: CoroutineScope,
    ) {
        suspend fun raw(): Preferences = dataStore.data.first()

        suspend fun writeRaw(names: Set<String>) {
            dataStore.edit { it[DISABLED] = names }
        }

        /**
         * Ends the store's scope, which is what closing one is: two stores over the same file at
         * once is an error DataStore reports, and a restart is one ending before the next opens.
         */
        suspend fun close() {
            scope.coroutineContext.job.cancelAndJoin()
        }
    }

    private companion object {
        val DISABLED = stringSetPreferencesKey("notification_channels_disabled")
    }
}
