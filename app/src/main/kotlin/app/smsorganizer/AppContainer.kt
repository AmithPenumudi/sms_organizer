package app.smsorganizer

import android.app.Application
import app.smsorganizer.core.telephony.PlatformDefaultSmsAppRepository

/**
 * Manual dependency injection: one container, created once in
 * [SmsOrganizerApp.onCreate] (ADR-0003, docs/03 §3.2). ViewModels get what they
 * need through a `viewModelFactory`; receivers and workers reach it through
 * `(context.applicationContext as SmsOrganizerApp).container`.
 *
 * Phase 1.1 needs exactly one dependency. The rest of the graph docs/03 §3.2
 * sketches -- database, repositories, classifier, use cases -- arrives with the
 * steps that first need it, so this file never claims a wiring that does not
 * exist.
 */
class AppContainer(
    application: Application,
) {
    /**
     * Typed as the implementation, not as `DefaultSmsAppRepository`, because the
     * composition root is the one place that may know a concrete type and
     * [MainActivity] needs [PlatformDefaultSmsAppRepository.createRequestRoleIntent],
     * which cannot be on the domain interface: `Intent` is Android and that
     * interface lives in a pure-Kotlin module (docs/03 §1). Everything else is
     * handed the interface.
     */
    val defaultSmsApp: PlatformDefaultSmsAppRepository by lazy {
        PlatformDefaultSmsAppRepository(application)
    }
}
