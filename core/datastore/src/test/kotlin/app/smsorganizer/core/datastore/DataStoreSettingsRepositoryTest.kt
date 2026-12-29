package app.smsorganizer.core.datastore

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import app.smsorganizer.core.domain.SettingsRepository
import app.smsorganizer.core.model.AutoCleanSettings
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
 * **TC-THEME-02** (docs/07 §3.22): the choice survives a restart, and what an
 * unwritten or unreadable file comes to.
 *
 * A real DataStore over a real file in a temporary directory, not a fake. The
 * claim being tested is about *persistence*, so the only honest subject is the
 * thing that persists -- a fake would be testing that a `MutableStateFlow`
 * remembers what was put in it.
 *
 * "A restart" here is: cancel the scope that owns the DataStore, which is what
 * ends its life, then build a second one over the same file. What that cannot
 * reach is the process really dying, which is docs/07 §7.2 row 1.8-b.
 */
class DataStoreSettingsRepositoryTest {
    @get:Rule
    val directory = TemporaryFolder()

    @Test
    fun `nothing chosen yet is follow the system`() =
        runTest {
            val store = open(file())

            assertThat(store.repository.theme.first()).isEqualTo(ThemePreference.FOLLOW_SYSTEM)

            store.close()
        }

    @Test
    fun `the chosen theme comes back out of the flow`() =
        runTest {
            val store = open(file())

            store.repository.setTheme(ThemePreference.DARK)

            assertThat(store.repository.theme.first()).isEqualTo(ThemePreference.DARK)
            store.close()
        }

    @Test
    fun `the choice survives a restart`() =
        runTest {
            val file = file()
            val before = open(file)
            before.repository.setTheme(ThemePreference.DARK)
            before.close()

            val after = open(file)

            assertThat(after.repository.theme.first()).isEqualTo(ThemePreference.DARK)
            after.close()
        }

    @Test
    fun `every choice survives a restart, including the default written on purpose`() =
        runTest {
            ThemePreference.entries.forEach { theme ->
                val file = file(name = "settings_${theme.name}")
                val before = open(file)
                before.repository.setTheme(theme)
                before.close()

                val after = open(file)

                assertThat(after.repository.theme.first()).isEqualTo(theme)
                after.close()
            }
        }

    /**
     * The stored value is the enum's *name*. Written down as a test because it
     * is a compatibility promise and not an implementation detail: an ordinal
     * would turn one user's choice into another the first time a value is added
     * to [ThemePreference].
     */
    @Test
    fun `the theme is stored by name`() =
        runTest {
            val file = file()
            val store = open(file)
            store.repository.setTheme(ThemePreference.DARK)
            store.close()

            val raw = open(file)
            val stored = raw.dataStoreValue()
            raw.close()

            assertThat(stored).isEqualTo("DARK")
        }

    /**
     * What a downgrade leaves behind: a name no [ThemePreference] answers to,
     * written by a later version that had one more value. It reads as the
     * default rather than as a crash in the theme wrapped around every screen.
     */
    @Test
    fun `a stored value no preference answers to reads as follow the system`() =
        runTest {
            val file = file()
            val store = open(file)
            store.writeRawTheme("MIDNIGHT")

            assertThat(store.repository.theme.first()).isEqualTo(ThemePreference.FOLLOW_SYSTEM)

            store.close()
        }

    /** And so does a value of the right shape in the wrong case. */
    @Test
    fun `the stored name is matched exactly`() =
        runTest {
            val file = file()
            val store = open(file)
            store.writeRawTheme("dark")

            assertThat(store.repository.theme.first()).isEqualTo(ThemePreference.FOLLOW_SYSTEM)

            store.close()
        }

    @Test
    fun `choosing the theme that is already chosen changes nothing`() =
        runTest {
            val store = open(file())
            store.repository.setTheme(ThemePreference.LIGHT)

            store.repository.setTheme(ThemePreference.LIGHT)

            assertThat(store.repository.theme.first()).isEqualTo(ThemePreference.LIGHT)
            store.close()
        }

    /**
     * A preferences file that cannot be read is an app with no theme, not an
     * app with no inbox: this flow is collected by the theme wrapped around
     * every screen, so an `IOException` let through here is a blank app over a
     * colour.
     */
    @Test
    fun `a file that cannot be read is the default, not an exception`() =
        runTest {
            val repository = DataStoreSettingsRepository(FailingDataStore(IOException("disk")))

            assertThat(repository.theme.first()).isEqualTo(ThemePreference.FOLLOW_SYSTEM)
        }

    /**
     * The other half, and the reason the `catch` names a type rather than
     * swallowing everything: an IO failure has a defined answer, and anything
     * else is a bug that must still be loud.
     */
    @Test
    fun `anything that is not an IO failure still comes out`() =
        runTest {
            val repository = DataStoreSettingsRepository(FailingDataStore(IllegalStateException("bug")))

            val thrown = runCatching { repository.theme.first() }.exceptionOrNull()

            assertThat(thrown).isInstanceOf(IllegalStateException::class.java)
        }

    /**
     * A settings file that is not a settings file -- a half-written one, or a
     * backup restored over it. Without the corruption handler the store would
     * fail every read *and every write* for the life of the install, which is a
     * user who can never pick a theme again; with it the file is replaced and
     * the next choice sticks.
     */
    @Test
    fun `a file that cannot be parsed is replaced rather than poisoning every read`() =
        runTest {
            val file = file()
            file.parentFile?.mkdirs()
            file.writeBytes("this is not a preferences file".toByteArray())

            val store = open(file)
            store.repository.setTheme(ThemePreference.DARK)
            store.close()

            val after = open(file)
            assertThat(after.repository.theme.first()).isEqualTo(ThemePreference.DARK)
            after.close()
        }

    // ---- FR-S8: auto-clean (step 2.3c, ADR-0021) ----

    @Test
    fun `auto-clean is off, at its default days, until chosen`() =
        runTest {
            val store = open(file())

            assertThat(store.repository.autoClean.first()).isEqualTo(AutoCleanSettings())
            assertThat(AutoCleanSettings().anyEnabled).isFalse()

            store.close()
        }

    @Test
    fun `every field of auto-clean survives a restart`() =
        runTest {
            val chosen =
                AutoCleanSettings(
                    otpEnabled = true,
                    otpDays = 3,
                    promoEnabled = true,
                    promoDays = 60,
                    blockedCountSeen = true,
                )
            val file = file()
            val before = open(file)
            before.repository.setAutoClean(chosen)
            before.close()

            val after = open(file)

            assertThat(after.repository.autoClean.first()).isEqualTo(chosen)
            after.close()
        }

    /** Each switch alone, so a field written to the wrong key shows. */
    @Test
    fun `each switch is stored under its own key`() =
        runTest {
            val store = open(file())

            store.repository.setAutoClean(AutoCleanSettings(otpEnabled = true, otpDays = 14))
            assertThat(store.repository.autoClean.first())
                .isEqualTo(AutoCleanSettings(otpEnabled = true, otpDays = 14, promoEnabled = false))

            store.repository.setAutoClean(AutoCleanSettings(promoEnabled = true, promoDays = 90))
            assertThat(store.repository.autoClean.first())
                .isEqualTo(AutoCleanSettings(otpEnabled = false, promoEnabled = true, promoDays = 90))
            store.close()
        }

    /** This is read by a worker that deletes messages: a stored 0 must never mean "older than now". */
    @Test
    fun `a stored N below its minimum is read as the minimum, whatever wrote it`() =
        runTest {
            val file = file()
            val store = open(file)
            store.writeRawAutoClean(otpDays = 0, promoDays = -3)

            assertThat(
                store.repository.autoClean
                    .first()
                    .otpDays,
            ).isEqualTo(AutoCleanSettings.MIN_OTP_DAYS)
            assertThat(
                store.repository.autoClean
                    .first()
                    .promoDays,
            ).isEqualTo(AutoCleanSettings.MIN_PROMO_DAYS)
            store.close()
        }

    @Test
    fun `writing an N below its minimum stores the minimum`() =
        runTest {
            val store = open(file())

            store.repository.setAutoClean(
                AutoCleanSettings(otpEnabled = true, otpDays = 0, promoEnabled = true, promoDays = 2),
            )

            // On disk too, not only as read: a later reader that forgot the lift would see it.
            assertThat(store.rawAutoCleanDays()).isEqualTo(1 to 7)

            assertThat(
                store.repository.autoClean
                    .first()
                    .otpDays,
            ).isEqualTo(1)
            assertThat(
                store.repository.autoClean
                    .first()
                    .promoDays,
            ).isEqualTo(7)
            store.close()
        }

    @Test
    fun `auto-clean is independent of the theme and of masking`() =
        runTest {
            val store = open(file())

            store.repository.setTheme(ThemePreference.DARK)
            store.repository.setMaskOtpDuringCall(true)
            store.repository.setAutoClean(AutoCleanSettings(otpEnabled = true))

            assertThat(store.repository.theme.first()).isEqualTo(ThemePreference.DARK)
            assertThat(store.repository.maskOtpDuringCall.first()).isTrue()
            assertThat(
                store.repository.autoClean
                    .first()
                    .otpEnabled,
            ).isTrue()
            store.close()
        }

    /** The unreadable file is off: it must not be a cleaner that turns itself on. */
    @Test
    fun `auto-clean is off when the file cannot be read, and anything else still comes out`() =
        runTest {
            val unreadable = DataStoreSettingsRepository(FailingDataStore(IOException("disk")))
            assertThat(unreadable.autoClean.first().anyEnabled).isFalse()

            val broken = DataStoreSettingsRepository(FailingDataStore(IllegalStateException("bug")))
            val failure = runCatching { broken.autoClean.first() }.exceptionOrNull()
            assertThat(failure).isInstanceOf(IllegalStateException::class.java)
        }

    // ---- FR-S11: mask one-time codes during a call (step 2.3b) ----

    @Test
    fun `masking is off until the user turns it on`() =
        runTest {
            val store = open(file())

            assertThat(store.repository.maskOtpDuringCall.first()).isFalse()

            store.close()
        }

    @Test
    fun `the masking choice survives a restart, on and off`() =
        runTest {
            for (enabled in listOf(true, false)) {
                val file = file(name = "settings_mask_$enabled")
                val before = open(file)
                before.repository.setMaskOtpDuringCall(enabled)
                before.close()

                val after = open(file)

                assertThat(after.repository.maskOtpDuringCall.first()).isEqualTo(enabled)
                after.close()
            }
        }

    /** Two preferences in one file: choosing one must not undo the other. */
    @Test
    fun `masking and the theme do not disturb each other`() =
        runTest {
            val store = open(file())

            store.repository.setTheme(ThemePreference.DARK)
            store.repository.setMaskOtpDuringCall(true)

            assertThat(store.repository.theme.first()).isEqualTo(ThemePreference.DARK)
            assertThat(store.repository.maskOtpDuringCall.first()).isTrue()
            store.close()
        }

    /** The unreadable file is the state of a phone that never turned it on: off, not a crash. */
    @Test
    fun `masking is off when the file cannot be read, and anything else still comes out`() =
        runTest {
            val unreadable = DataStoreSettingsRepository(FailingDataStore(IOException("disk")))
            assertThat(unreadable.maskOtpDuringCall.first()).isFalse()

            val broken = DataStoreSettingsRepository(FailingDataStore(IllegalStateException("bug")))
            val failure = runCatching { broken.maskOtpDuringCall.first() }.exceptionOrNull()
            assertThat(failure).isInstanceOf(IllegalStateException::class.java)
        }

    /** A store whose every read fails, which no file in a test can be made to do on demand. */
    private class FailingDataStore(
        private val failure: Throwable,
    ) : DataStore<Preferences> {
        override val data: Flow<Preferences> = flow { throw failure }

        override suspend fun updateData(transform: suspend (Preferences) -> Preferences): Preferences =
            throw UnsupportedOperationException("this store only fails to read")
    }

    private fun file(name: String = "settings") = File(directory.root, "$name.preferences_pb")

    private fun open(file: File): OpenStore {
        // The production assembly, through a scope of this test's own: closing
        // that scope is the end of this DataStore's life, and two live
        // DataStores over one file is unsupported -- which is exactly why a
        // restart has to be modelled as a close. `settingsDataStore` and not a
        // `PreferenceDataStoreFactory.create` written here, so that what these
        // tests exercise is the store the app ships, corruption handler and all.
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val dataStore = settingsDataStore(scope = scope, produceFile = { file })
        return OpenStore(DataStoreSettingsRepository(dataStore), dataStore, scope)
    }

    private class OpenStore(
        val repository: SettingsRepository,
        private val dataStore: DataStore<Preferences>,
        private val scope: CoroutineScope,
    ) {
        /** The raw string on disk under the key the repository writes. */
        suspend fun dataStoreValue(): String? = dataStore.data.first()[THEME]

        /** The N values as they are on disk, un-lifted. */
        suspend fun rawAutoCleanDays(): Pair<Int?, Int?> {
            val preferences = dataStore.data.first()
            return preferences[
                androidx.datastore.preferences.core
                    .intPreferencesKey("auto_clean_otp_days"),
            ] to
                preferences[
                    androidx.datastore.preferences.core
                        .intPreferencesKey("auto_clean_promo_days"),
                ]
        }

        /** Writes raw N values, as a damaged file or a later version might. */
        suspend fun writeRawAutoClean(
            otpDays: Int,
            promoDays: Int,
        ) {
            dataStore.edit { preferences ->
                preferences[
                    androidx.datastore.preferences.core
                        .intPreferencesKey("auto_clean_otp_days"),
                ] = otpDays
                preferences[
                    androidx.datastore.preferences.core
                        .intPreferencesKey("auto_clean_promo_days"),
                ] = promoDays
            }
        }

        /** Writes [value] under that key, as a future version of the app might. */
        suspend fun writeRawTheme(value: String) {
            dataStore.edit { preferences -> preferences[THEME] = value }
        }

        /**
         * Ends this store's life and **waits** for it to be over. Cancelling the
         * scope only asks: DataStore releases its hold on the file from a
         * completion handler, so a second store opened before that handler has
         * run is told there are two active on one file. The join is the
         * difference between a restart and a race.
         */
        suspend fun close() {
            scope.coroutineContext.job.cancelAndJoin()
        }

        private companion object {
            val THEME = stringPreferencesKey("theme")
        }
    }
}
