package app.smsorganizer.core.testing

import app.smsorganizer.core.domain.SettingsRepository
import app.smsorganizer.core.model.AppLockSettings
import app.smsorganizer.core.model.AutoCleanSettings
import app.smsorganizer.core.model.MessageChannelId
import app.smsorganizer.core.model.ThemePreference
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map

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

    val disabledChannelsStored = MutableStateFlow(emptySet<MessageChannelId>())

    /**
     * Made to fail on collection, for a caller that must not depend on
     * [SettingsRepository.disabledChannels] keeping its promise never to
     * (FR-S12, step 2.10).
     *
     * The interface says this flow never fails, and `DataStoreSettingsRepository`
     * makes that true with a `catch`. So this is **not** a case the contract
     * allows: it is here so a test can prove that the layers above do not *rely*
     * on the contract -- a screen that collected this and died would take the
     * whole of Settings down over a notification preference.
     *
     * It is not where `ClassifyAndNotify`'s fail-open is tested. That one is
     * proved by handing the use case a `channelEnabled` that throws, which is
     * narrower and does not need a repository at all.
     */
    var disabledChannelsFailure: Throwable? = null

    override val disabledChannels: Flow<Set<MessageChannelId>>
        get() =
            disabledChannelsStored.map { stored ->
                disabledChannelsFailure?.let { throw it } ?: stored
            }

    override suspend fun setChannelEnabled(
        channel: MessageChannelId,
        enabled: Boolean,
    ) {
        disabledChannelsStored.value =
            if (enabled) {
                disabledChannelsStored.value - channel
            } else {
                disabledChannelsStored.value + channel
            }
    }
}
