package app.smsorganizer.feature.settings

import app.smsorganizer.core.domain.DeviceLockCapability

/** A phone that can ask for a credential: what every Settings test other than the lock's own assumes. */
internal fun available() = DeviceLockCapability.AVAILABLE
