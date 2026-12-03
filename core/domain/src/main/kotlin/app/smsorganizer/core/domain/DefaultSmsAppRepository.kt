package app.smsorganizer.core.domain

import kotlinx.coroutines.flow.Flow

/**
 * Whether this app currently holds Android's SMS role, i.e. whether it is the
 * phone's default SMS app (FR-M1).
 *
 * This is the only thing the rest of the app needs to know in order to honour
 * FR-M13: while the answer is `false` the app is in read-only mode -- it shows a
 * banner, disables everything that writes, and touches no SMS API at all, which
 * is both a Play requirement and docs/10 §1.2.
 *
 * The interface lives here, in the pure-Kotlin domain module, because
 * `feature:*` may not see `core:telephony` (docs/03 §1). Deliberately no
 * `Intent` anywhere in the signatures for the same reason: the implementation in
 * `core:telephony` owns every platform detail, including the API-level split
 * between `RoleManager` (Android 10+) and `Telephony.Sms.getDefaultSmsPackage`
 * (API 26-28).
 */
interface DefaultSmsAppRepository {
    /**
     * Reads the current answer. Cheap (a single system query), so it is safe to
     * call on the main thread from `onResume`, which docs/02 §4.5 requires in
     * addition to the broadcast, because the user can change the default SMS app
     * in Settings while this app is in the background.
     */
    fun isDefaultSmsApp(): Boolean

    /**
     * Emits the current answer immediately and then again on every change, so a
     * screen that collects this flips in and out of read-only mode on its own
     * (FR-M13).
     */
    fun observeIsDefaultSmsApp(): Flow<Boolean>

    /**
     * False on a device that has no SMS role to give -- a Wi-Fi-only tablet, for
     * example. There the app can never leave read-only mode, so the UI offers an
     * explanation instead of a button that would do nothing.
     */
    fun isSmsRoleAvailable(): Boolean
}
