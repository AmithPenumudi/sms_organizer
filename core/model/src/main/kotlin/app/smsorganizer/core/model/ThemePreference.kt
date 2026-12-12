package app.smsorganizer.core.model

/**
 * What the user chose in Settings about light and dark (FR-U1, step 1.8).
 *
 * In `core:model` and not in `core:datastore`, because two modules that may not
 * see each other both need it: `core:designsystem` turns it into a colour scheme
 * and may not depend on anything but this module (docs/03 §1), and
 * `core:domain`'s `SettingsRepository` stores it.
 *
 * [FOLLOW_SYSTEM] is the default FR-U1 names, and it is also what an unreadable
 * stored value comes to -- see `SettingsRepository.theme`. It is deliberately a
 * value of its own rather than a null [ThemePreference], so that "the user has
 * not chosen" and "the user chose to follow the phone" are the same state: they
 * behave identically and a user cannot tell them apart, so a type that
 * distinguished them would be describing a difference nobody can observe.
 *
 * Stored by **name**, never by ordinal (`DataStoreSettingsRepository`), so
 * adding a value here or reordering these three cannot silently change what an
 * existing user picked.
 */
enum class ThemePreference {
    LIGHT,
    DARK,
    FOLLOW_SYSTEM,
}
