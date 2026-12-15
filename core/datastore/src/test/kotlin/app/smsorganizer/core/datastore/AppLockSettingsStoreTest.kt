package app.smsorganizer.core.datastore

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import app.smsorganizer.core.model.AppLockSettings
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
 * **TC-LOCK-01 and TC-LOCK-02h** (docs/07 §3.20): the app-lock preference in a real DataStore over a real file,
 * and what each way of not being able to read it comes to.
 */
class AppLockSettingsStoreTest {
    @get:Rule
    val directory = TemporaryFolder()

    @Test
    fun `a fresh store is off at the default grace period`() =
        runTest {
            val store = open(file())

            assertThat(store.repository.appLock.first()).isEqualTo(AppLockSettings(enabled = false, graceSeconds = 60))

            store.close()
        }

    @Test
    fun `every offered grace period survives a restart, on and off`() =
        runTest {
            for (enabled in listOf(true, false)) {
                for (seconds in AppLockSettings.GRACE_CHOICES) {
                    val file = file("lock_${enabled}_$seconds")
                    val before = open(file)
                    before.repository.setAppLock(AppLockSettings(enabled, seconds))
                    before.close()

                    val after = open(file)

                    assertThat(after.repository.appLock.first()).isEqualTo(AppLockSettings(enabled, seconds))
                    after.close()
                }
            }
        }

    @Test
    fun `the grace period is stored in seconds, not as an index`() =
        runTest {
            val store = open(file())

            store.repository.setAppLock(AppLockSettings(true, 300))

            assertThat(store.raw()[GRACE]).isEqualTo(300)
            assertThat(store.raw()[ENABLED]).isTrue()
            store.close()
        }

    @Test
    fun `a stored value nobody offered reads as the default, and a written one is stored as the default`() =
        runTest {
            val store = open(file())
            store.writeRaw(enabled = true, grace = 7)

            assertThat(store.repository.appLock.first()).isEqualTo(AppLockSettings(true, 60))

            store.repository.setAppLock(AppLockSettings(true, 7))
            assertThat(store.raw()[GRACE]).isEqualTo(60)
            store.close()
        }

    @Test
    fun `a stored zero that nobody wrote through the app is still every time, because zero is offered`() =
        runTest {
            val store = open(file())
            store.writeRaw(enabled = true, grace = 0)

            assertThat(
                store.repository.appLock
                    .first()
                    .graceSeconds,
            ).isEqualTo(0)
            store.close()
        }

    @Test
    fun `the lock and the theme do not disturb each other`() =
        runTest {
            val store = open(file())

            store.repository.setTheme(ThemePreference.DARK)
            store.repository.setAppLock(AppLockSettings(true, 30))
            store.repository.setMaskOtpDuringCall(true)

            assertThat(store.repository.theme.first()).isEqualTo(ThemePreference.DARK)
            assertThat(store.repository.appLock.first()).isEqualTo(AppLockSettings(true, 30))
            assertThat(store.repository.maskOtpDuringCall.first()).isTrue()
            store.close()
        }

    /** The failure injected (docs/10 §4.6): off would open the app to whoever holds the phone. */
    @Test
    fun `a file that cannot be read means the lock is on, not off`() =
        runTest {
            val repository = DataStoreSettingsRepository(FailingDataStore(IOException("disk")))

            assertThat(repository.appLock.first()).isEqualTo(AppLockSettings.UNREADABLE)
            assertThat(repository.appLock.first().enabled).isTrue()
        }

    @Test
    fun `an unreadable file still reads the other preferences as their defaults`() =
        runTest {
            val repository = DataStoreSettingsRepository(FailingDataStore(IOException("disk")))

            assertThat(repository.theme.first()).isEqualTo(ThemePreference.FOLLOW_SYSTEM)
            assertThat(repository.maskOtpDuringCall.first()).isFalse()
        }

    @Test
    fun `anything that is not an IO failure still comes out of the lock flow`() =
        runTest {
            val repository = DataStoreSettingsRepository(FailingDataStore(IllegalStateException("bug")))

            val failure = runCatching { repository.appLock.first() }.exceptionOrNull()

            assertThat(failure).isInstanceOf(IllegalStateException::class.java)
        }

    /**
     * **A limit, recorded because it was tested and not assumed.** A file that is *present but not
     * parseable* is replaced by the store's corruption handler with an empty one, which reads as
     * off. That fails OPEN. Only a file that cannot be *read* fails closed (the test above).
     */
    @Test
    fun `a corrupt file is replaced and reads as off - this fails open and the ADR says so`() =
        runTest {
            val file = file()
            file.parentFile?.mkdirs()
            file.writeBytes("this is not a preferences file".toByteArray())
            val store = open(file)

            assertThat(
                store.repository.appLock
                    .first()
                    .enabled,
            ).isFalse()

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

        suspend fun writeRaw(
            enabled: Boolean,
            grace: Int,
        ) {
            dataStore.edit {
                it[ENABLED] = enabled
                it[GRACE] = grace
            }
        }

        suspend fun close() = scope.coroutineContext.job.cancelAndJoin()
    }

    private companion object {
        val ENABLED = booleanPreferencesKey("app_lock_enabled")
        val GRACE = intPreferencesKey("app_lock_grace_seconds")
    }
}
