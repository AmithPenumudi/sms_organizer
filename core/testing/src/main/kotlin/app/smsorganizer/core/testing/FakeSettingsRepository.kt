package app.smsorganizer.core.testing

import app.smsorganizer.core.domain.SettingsRepository
import app.smsorganizer.core.model.AppLockSettings
import app.smsorganizer.core.model.AutoCleanSettings
import app.smsorganizer.core.model.ThemePreference
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * The user's preferences, for the modules that cannot see the real one: the
 * DataStore implementation lives in `core:datastore`, which `core:domain` and
 * the features may not depend on (docs/03 §1).
 *
 * A `MutableStateFlow` and not a map of recorded calls, because what every
 * caller of [SettingsRepository] actually depends on is that a write comes back
 * out of the flow -- a fake that only recorded `setTheme` would let a screen
 * pass its tests while showing the user a choice that never took effect.
 *
 * [theme] is public and mutable on purpose: a test that wants the app to start
 * in dark sets it directly, which is the one thing a user cannot do and a
 * restart can.
 */
class FakeSettingsRepository(
    theme: ThemePreference = ThemePreference.FOLLOW_SYSTEM,
) : SettingsRepository {
    val stored = MutableStateFlow(theme)

    override val theme: Flow<ThemePreference> get() = stored

    override suspend fun setTheme(theme: ThemePreference) {
        stored.value = theme
    }

    val autoCleanStored = MutableStateFlow(AutoCleanSettings())

    override val autoClean: Flow<AutoCleanSettings> get() = autoCleanStored

    override suspend fun setAutoClean(settings: AutoCleanSettings) {
        autoCleanStored.value = settings.coerced()
    }

    val maskStored = MutableStateFlow(false)

    override val maskOtpDuringCall: Flow<Boolean> get() = maskStored

    override suspend fun setMaskOtpDuringCall(enabled: Boolean) {
        maskStored.value = enabled
    }

    val appLockStored = MutableStateFlow(AppLockSettings())

    override val appLock: Flow<AppLockSettings> get() = appLockStored

    override suspend fun setAppLock(settings: AppLockSettings) {
        appLockStored.value = settings.coerced()
    }
}
