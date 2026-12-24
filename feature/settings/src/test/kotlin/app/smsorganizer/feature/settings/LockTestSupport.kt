package app.smsorganizer.feature.settings

import app.smsorganizer.core.domain.DeviceLockCapability
import app.smsorganizer.core.domain.SystemNotificationState

/** A phone that can ask for a credential: what every Settings test other than the lock's own assumes. */
internal fun available() = DeviceLockCapability.AVAILABLE

/**
 * A phone where Android allows every notification (FR-S12): what every Settings test but the
 * notification switches' own assumes.
 *
 * Named rather than defaulted in `SettingsViewModel`'s constructor on purpose. A default meaning
 * "everything allowed" would let a test of the switches pass without ever saying what the system
 * was doing, which is the shape of a test that proves nothing.
 */
internal fun allowAllNotifications() = SystemNotificationState()
