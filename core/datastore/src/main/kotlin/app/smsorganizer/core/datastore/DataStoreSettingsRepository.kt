package app.smsorganizer.core.datastore

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStoreFile
import app.smsorganizer.core.domain.SettingsRepository
import app.smsorganizer.core.model.ThemePreference
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import java.io.File
import java.io.IOException

/**
 * [SettingsRepository] over a Preferences DataStore (step 1.8, ADR-0013).
 *
 * It takes the [DataStore] rather than a `Context` and building its own, which
 * is what makes **TC-THEME-02** a test rather than a device row: the test points
 * two of these at one file in a temporary directory, which is what surviving a
 * restart actually is. [preferencesSettingsRepository] builds the real one.
 *
 * `internal`, with [preferencesSettingsRepository] as the module's whole API: a
 * `DataStore<Preferences>` is this module's business and nothing outside it has
 * any use for the type -- the composition root wants a [SettingsRepository] and
 * `core:domain` is where that word is defined.
 *
 * Nothing in here is message content, a sender or a code, so none of CLAUDE.md's
 * logging rules bite -- and there is no logging in it at all, because a
 * preference that will not load has a defined answer rather than a report.
 */
internal class DataStoreSettingsRepository(
    private val dataStore: DataStore<Preferences>,
) : SettingsRepository {
    // The `catch` is there because a preferences file that cannot be read is an
    // app with no theme, not an app with no inbox: this flow is collected by the
    // composition root wrapped around every screen, so letting the IOException
    // through would take the whole UI down over a colour. Only IOException --
    // anything else is a bug and must still be loud.
    override val theme: Flow<ThemePreference> =
        dataStore
            .data
            .catch { failure -> if (failure is IOException) emit(emptyPreferences()) else throw failure }
            .map { preferences -> preferences[THEME].toThemePreference() }

    override suspend fun setTheme(theme: ThemePreference) {
        dataStore.edit { preferences -> preferences[THEME] = theme.name }
    }

    // Off when nothing is stored or the file cannot be read: FR-S11 is opt-in, so
    // the unreadable file is the state of a phone that never turned it on.
    override val maskOtpDuringCall: Flow<Boolean> =
        dataStore
            .data
            .catch { failure -> if (failure is IOException) emit(emptyPreferences()) else throw failure }
            .map { preferences -> preferences[MASK_OTP_DURING_CALL] ?: false }

    override suspend fun setMaskOtpDuringCall(enabled: Boolean) {
        dataStore.edit { preferences -> preferences[MASK_OTP_DURING_CALL] = enabled }
    }

    private companion object {
        /**
         * The stored value is the enum's **name** and not its ordinal, so that
         * adding a [ThemePreference] or reordering the three cannot silently
         * turn one user's choice into another.
         */
        val THEME = stringPreferencesKey("theme")

        /** FR-S11. Absent is off. */
        val MASK_OTP_DURING_CALL = booleanPreferencesKey("mask_otp_during_call")

        /**
         * Nothing stored, or something no [ThemePreference] answers to, is
         * [ThemePreference.FOLLOW_SYSTEM] -- FR-U1's own default. The second
         * case is not hypothetical: it is what a downgrade from a version that
         * added a value leaves on disk, and it has to read as the default rather
         * than as a crash.
         */
        fun String?.toThemePreference(): ThemePreference =
            ThemePreference.entries.firstOrNull { it.name == this } ?: ThemePreference.FOLLOW_SYSTEM
    }
}

/**
 * The user's preferences, stored in the app's own settings file (FR-U1). This is
 * the whole of this module's API: hand it a `Context`, get a
 * [SettingsRepository].
 *
 * Named for what backs it rather than for what it returns, so that the
 * composition root's own `settingsRepository` property and this function cannot
 * be read as the same name (`AppContainer`).
 */
fun preferencesSettingsRepository(context: Context): SettingsRepository =
    DataStoreSettingsRepository(
        settingsDataStore(scope = settingsScope(), produceFile = { settingsFile(context) }),
    )

/**
 * The settings store itself: how this app's preferences are kept, with the file
 * and the lifetime left to the caller.
 *
 * **It takes the file and the scope rather than a `Context`** so that the tests
 * go through *this* function and not through a second, slightly different
 * assembly of their own. A `PreferenceDataStoreFactory.create` written in a test
 * is a closed loop: it would agree with whatever the test expected and say
 * nothing about the store the app ships -- and it is exactly how the corruption
 * handler here came to be untested the first time it was written.
 *
 * The **scope is the store's lifetime**, which is why it is a parameter: in the
 * app it lasts as long as the process, and a test ends one to open another over
 * the same file, which is what a restart is (**TC-THEME-02**).
 *
 * The **corruption handler** is the other half of [DataStoreSettingsRepository]'s
 * `catch`: that one answers a file it cannot *read*, this one replaces a file it
 * cannot *parse*. Without it a settings file that is not a settings file --
 * half-written, or restored over -- fails every read *and every write* for the
 * life of the install, which is a user who can never pick a theme again.
 */
internal fun settingsDataStore(
    scope: CoroutineScope,
    produceFile: () -> File,
): DataStore<Preferences> =
    PreferenceDataStoreFactory.create(
        corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
        scope = scope,
        produceFile = produceFile,
    )

/**
 * Where the app's own settings file lives.
 *
 * `preferencesDataStoreFile` puts it in the app's own `datastore/` directory,
 * which `allowBackup=false` keeps off any cloud (NFR-1). It is **not**
 * encrypted, and that is the decision in `02-architecture.md` §3.3: losing the
 * Keystore key should cost the user their labels, not their theme.
 */
private fun settingsFile(context: Context): File = context.preferencesDataStoreFile(SETTINGS_FILE)

/**
 * A `SupervisorJob` on `Dispatchers.IO`, which is what DataStore would have
 * built for itself: one small file, written off the main thread, for as long as
 * the process lasts. Named here because this is the composition side of the
 * module and the one place allowed to know a dispatcher (docs/03 §3.2).
 */
private fun settingsScope(): CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

/** Without an extension: `preferencesDataStoreFile` adds `.preferences_pb`. */
private const val SETTINGS_FILE = "settings"
