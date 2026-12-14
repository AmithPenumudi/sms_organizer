package app.smsorganizer.feature.settings

import app.smsorganizer.core.domain.AutoClean
import app.smsorganizer.core.model.AutoCleanSettings

/** A preview for the tests that are about something else: nothing would be deleted. */
@Suppress("UNUSED_PARAMETER")
internal suspend fun noPreview(settings: AutoCleanSettings): AutoClean.Count = AutoClean.Count(0, 0)
