package app.smsorganizer.core.datastore

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStoreFile
import app.smsorganizer.core.domain.SettingsRepository
import app.smsorganizer.core.model.AppLockSettings
import app.smsorganizer.core.model.AutoCleanSettings
import app.smsorganizer.core.model.MessageChannelId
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

    // Off with nothing stored or an unreadable file, and each N lifted to its minimum:
    // this is read by a worker that deletes messages, so a stored 0 must not mean "older than now".
    override val autoClean: Flow<AutoCleanSettings> =
        dataStore
            .data
            .catch { failure -> if (failure is IOException) emit(emptyPreferences()) else throw failure }
            .map { preferences ->
                AutoCleanSettings(
                    otpEnabled = preferences[CLEAN_OTP] ?: false,
                    otpDays = preferences[CLEAN_OTP_DAYS] ?: AutoCleanSettings.DEFAULT_OTP_DAYS,
                    promoEnabled = preferences[CLEAN_PROMO] ?: false,
                    promoDays = preferences[CLEAN_PROMO_DAYS] ?: AutoCleanSettings.DEFAULT_PROMO_DAYS,
                    blockedCountSeen = preferences[CLEAN_BLOCKED_SEEN] ?: false,
                ).coerced()
            }

    override suspend fun setAutoClean(settings: AutoCleanSettings) {
        val clean = settings.coerced()
        dataStore.edit { preferences ->
            preferences[CLEAN_OTP] = clean.otpEnabled
            preferences[CLEAN_OTP_DAYS] = clean.otpDays
            preferences[CLEAN_PROMO] = clean.promoEnabled
            preferences[CLEAN_PROMO_DAYS] = clean.promoDays
            preferences[CLEAN_BLOCKED_SEEN] = clean.blockedCountSeen
        }
    }

    // The one preference that reads an unreadable file as something other than its default
    // (AppLockSettings.UNREADABLE): off would open the app to whoever holds the phone.
    override val appLock: Flow<AppLockSettings> =
        dataStore
            .data
            .catch { failure -> if (failure is IOException) emit(UNREADABLE_PREFERENCES) else throw failure }
            .map { preferences ->
                if (preferences === UNREADABLE_PREFERENCES) {
                    AppLockSettings.UNREADABLE
                } else {
                    AppLockSettings(
                        enabled = preferences[APP_LOCK] ?: false,
                        graceSeconds = preferences[APP_LOCK_GRACE_SECONDS] ?: AppLockSettings.DEFAULT_GRACE_SECONDS,
                    ).coerced()
                }
            }

    override suspend fun setAppLock(settings: AppLockSettings) {
        val lock = settings.coerced()
        dataStore.edit { preferences ->
            preferences[APP_LOCK] = lock.enabled
            preferences[APP_LOCK_GRACE_SECONDS] = lock.graceSeconds
        }
    }

    override suspend fun setMaskOtpDuringCall(enabled: Boolean) {
        dataStore.edit { preferences -> preferences[MASK_OTP_DURING_CALL] = enabled }
    }

    // Empty when nothing is stored or the file cannot be read: every channel notifies
    // until the user switches one off, and an unreadable file must not be the reason a
    // message goes unannounced (FR-S12, ADR-0041).
    override val disabledChannels: Flow<Set<MessageChannelId>> =
        dataStore
            .data
            .catch { failure -> if (failure is IOException) emit(emptyPreferences()) else throw failure }
            .map { preferences -> preferences[CHANNELS_DISABLED].toChannelIds() }

    override suspend fun setChannelEnabled(
        channel: MessageChannelId,
        enabled: Boolean,
    ) {
        // Read and write inside one `edit`, which is what makes it atomic: two rows
        // flipped quickly must not each write back the set as it was when they were drawn.
        dataStore.edit { preferences ->
            val stored = preferences[CHANNELS_DISABLED].orEmpty()
            preferences[CHANNELS_DISABLED] =
                if (enabled) stored - channel.name else stored + channel.name
        }
    }

    private companion object {
        /**
         * The stored value is the enum's **name** and not its ordinal, so that
         * adding a [ThemePreference] or reordering the three cannot silently
         * turn one user's choice into another.
         */
        val THEME = stringPreferencesKey("theme")

        /** FR-S8 (ADR-0021). Absent is off, and the default N. */
        val CLEAN_OTP = booleanPreferencesKey("auto_clean_otp")
        val CLEAN_OTP_DAYS = intPreferencesKey("auto_clean_otp_days")
        val CLEAN_PROMO = booleanPreferencesKey("auto_clean_promo")
        val CLEAN_PROMO_DAYS = intPreferencesKey("auto_clean_promo_days")
        val CLEAN_BLOCKED_SEEN = booleanPreferencesKey("auto_clean_blocked_count_seen")

        /** FR-P1. Absent is off, and the default grace period. */
        val APP_LOCK = booleanPreferencesKey("app_lock_enabled")
        val APP_LOCK_GRACE_SECONDS = intPreferencesKey("app_lock_grace_seconds")

        /** A marker emitted in place of a file that could not be read; compared by identity. */
        val UNREADABLE_PREFERENCES: Preferences = emptyPreferences()

        /** FR-S11. Absent is off. */
        val MASK_OTP_DURING_CALL = booleanPreferencesKey("mask_otp_during_call")

        /**
         * FR-S12. The channels the user switched **off**, by
         * [MessageChannelId.name] -- the enum's name and not its ordinal, by the
         * rule [THEME] follows, and not [MessageChannelId.id], which is Android's
         * own key and would read as a second place the channel is named.
         * Absent is the empty set: everything notifies.
         */
        val CHANNELS_DISABLED = stringSetPreferencesKey("notification_channels_disabled")

        /**
         * Nothing stored, or something no [ThemePreference] answers to, is
         * [ThemePreference.FOLLOW_SYSTEM] -- FR-U1's own default. The second
         * case is not hypothetical: it is what a downgrade from a version that
         * added a value leaves on disk, and it has to read as the default rather
         * than as a crash.
         */
        fun String?.toThemePreference(): ThemePreference =
            ThemePreference.entries.firstOrNull { it.name == this } ?: ThemePreference.FOLLOW_SYSTEM

        /**
         * A stored name no [MessageChannelId] answers to is **dropped, not
         * fatal**: that is what a downgrade from a version which added a channel
         * leaves behind, and a set the app cannot parse must not cost the user
         * every notification. The dropped name stays in the file, so upgrading
         * again restores the choice.
         */
        fun Set<String>?.toChannelIds(): Set<MessageChannelId> =
            orEmpty().mapNotNullTo(mutableSetOf()) { name -> MessageChannelId.named(name) }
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
