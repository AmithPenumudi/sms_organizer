package app.smsorganizer.feature.onboarding

import app.smsorganizer.core.domain.DefaultSmsAppRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow

/**
 * Fake over mocks (docs/07 §2).
 *
 * It lives in this module rather than in `core:testing`, which is a JVM module
 * holding fakes for JVM interfaces only; the Android-side fakes get their own
 * module when phase 1 needs them (docs/03 §1). `DefaultSmsAppRepository` is a
 * domain interface with no Android in its signatures, so it could move there
 * later without changing shape.
 *
 * It separates the two ways the answer can change, because the production code
 * has to handle both (docs/02 §4.5): the system broadcast, and the user changing
 * the default in Settings while this app is in the background, which only a
 * re-read on resume can notice.
 */
class FakeDefaultSmsAppRepository(
    isDefaultSmsApp: Boolean = false,
    private val roleAvailable: Boolean = true,
) : DefaultSmsAppRepository {
    private var current: Boolean = isDefaultSmsApp
    private val broadcasts = MutableSharedFlow<Boolean>(extraBufferCapacity = BUFFER)

    /** Counts reads, so a test can show the resume re-check really happened. */
    var reads: Int = 0
        private set

    override fun isDefaultSmsApp(): Boolean {
        reads++
        return current
    }

    override fun observeIsDefaultSmsApp(): Flow<Boolean> = broadcasts

    override fun isSmsRoleAvailable(): Boolean = roleAvailable

    /** The role changed and the system told us (`ACTION_DEFAULT_SMS_PACKAGE_CHANGED`). */
    suspend fun broadcastRoleChange(isDefaultSmsApp: Boolean) {
        current = isDefaultSmsApp
        broadcasts.emit(isDefaultSmsApp)
    }

    /** The role changed while nothing was listening; only a re-read can see it. */
    fun changeRoleWithoutBroadcast(isDefaultSmsApp: Boolean) {
        current = isDefaultSmsApp
    }

    private companion object {
        const val BUFFER = 8
    }
}
