package app.smsorganizer.core.telephony

import android.telephony.SmsManager
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowSmsManager

/**
 * Robolectric's own `SmsManager` shadow with one gap filled: `divideMessage`.
 *
 * The real method asks the subscription which alphabet it will encode in, and
 * Robolectric answers `UnsupportedOperationException: Sms is not supported`
 * unless the manager is bound to a subscription. That makes the one case where
 * no SIM was chosen -- the platform-default manager -- impossible to reach,
 * which is exactly the case [SmsSenderDefaultSubscriptionTest] is about.
 *
 * It returns the body as a single part, which is enough for that test and is
 * deliberately *not* used by [SmsSenderTest]: the real dividing is what that
 * class asserts, and a fake split there would assert nothing.
 *
 * **Every test class that makes the platform-default `SmsManager` has to name
 * this shadow**, which is why [MmsWapPushReceiverTest] does although it never
 * divides a message. Below API 31 `getDefault()` hands back a `static final`
 * singleton created once per sandbox, and the shadow attached to it is the one
 * in force when it was first made. Two classes with different shadow maps
 * therefore share the object and disagree about its shadow, and the second one
 * to run fails with a `ClassCastException` naming two shadow classes and no
 * code of ours. `ShadowSmsManager.reset()` does not help: it clears the
 * per-subscription map and leaves the singleton alone.
 */
@Implements(SmsManager::class)
class ShadowDividingSmsManager : ShadowSmsManager() {
    // Public, although Robolectric's own shadows declare their `@Implementation`
    // methods protected: it finds them by reflection either way, and a protected
    // member of a final Kotlin class is private in practice, which detekt
    // rightly objects to.
    @Implementation
    fun divideMessage(text: String): ArrayList<String> = arrayListOf(text)

}
