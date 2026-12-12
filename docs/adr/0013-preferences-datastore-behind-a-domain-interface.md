# 0013. Preferences live in a Preferences DataStore behind a domain interface, and the theme is resolved at the composition root
Date: 2026-12-10 · Status: Accepted

## Context
`02-architecture.md` §3.3 has had one row for settings since phase 0:

> `SettingsRepository` | Jetpack DataStore (**Proto or Preferences**) for user
> settings: theme (FR-U1), app lock (FR-P1), auto-clean (FR-S8). Not in the
> encrypted database on purpose -- losing the keystore key should cost the user
> their theme, not the app.

Step 1.8 is the step that builds it, and it has to settle three things the row
leaves open: which DataStore, where the interface lives, and who reads the
preference and turns it into colours.

The third is the one with a real constraint behind it. `SmsOrganizerTheme` is in
`core:designsystem`, and docs/03 §1 forbids that module from seeing
`core:domain` -- a component that could reach a repository would be a screen. So
the theme **cannot** read the preference, whatever the plan's one-line summary
of the step says ("read by `SmsOrganizerTheme`"). Something above it has to.

## Decision
**Preferences DataStore, behind `SettingsRepository` in `core:domain`, with the
choice resolved to a `Boolean` at the composition root.**

- **`core:datastore` is created in this step**, as docs/03 §1 said it would be,
  as an Android library. Its whole public API is one function:
  `preferencesSettingsRepository(context): SettingsRepository`. The
  `DataStore<Preferences>` type and the class that uses it are `internal`, so
  nothing outside the module ever names either.
- **The interface is in `core:domain`,** next to `MessageRepository`,
  `ContactRepository` and the rest. That is what lets a ViewModel and a fake talk
  about settings without a `Context`, and it is why `FakeSettingsRepository` can
  live in `core:testing` with every other fake.
- **The stored value is the enum's name**, `"DARK"`, not its ordinal. A name
  nothing answers to -- what a downgrade from a later version leaves behind --
  reads as `FOLLOW_SYSTEM`, FR-U1's own default.
- **`SmsOrganizerTheme` keeps its `darkTheme: Boolean`.** The mapping from the
  preference to that boolean is one named `@Composable` function beside it,
  `isDarkTheme(ThemePreference)`, which takes `core:model` and nothing else.
- **The preference is collected in exactly one place:** `SmsOrganizerAppTheme`
  in `:app`, wrapped around the whole nav graph. Choosing Dark in Settings
  recolours Settings, the inbox behind it and everything opened afterwards, with
  no activity recreated (**TC-THEME-01**).
- **`core:datastore` may depend on `core:model` and `core:domain`,** which is a
  correction to docs/03 §1's table (`model` only), made in the same PR. It is the
  row `core:telephony` and `core:notifications` already have, for the same
  reason: a module that implements a domain interface over an Android API has to
  see the interface.

## Consequences
- **The settings file is not encrypted, and that is the §3.3 decision kept.**
  It holds a theme today and will hold an auto-clean interval and an app-lock
  flag (FR-S8, FR-P1): no message body, no sender, no code, nothing NFR-2's
  SQLCipher database exists for. `allowBackup=false` still keeps it off any
  cloud.
- **No schema and no migration.** A Preferences DataStore is string keys, so
  adding the 2.3 and 2.8 preferences costs a key each and no version bump, and a
  key that is not there yet is a default rather than a migration.
  The price is that a typo in a key is not a compile error, which is why there
  is exactly one `stringPreferencesKey` per preference and it is private.
- **A preference that cannot be read has an answer rather than an exception.**
  An unreadable file emits `FOLLOW_SYSTEM`, and a corrupt one is replaced. The
  flow is collected above every screen in the app, so a throw there is a blank
  app over a colour.
- **`SmsOrganizerTheme`'s call sites did not change.** Every preview, screenshot
  baseline and screen test still passes a `Boolean`, which is what they want: a
  baseline should say which colours it is, not which preference it came from.
- **One frame of the default at every cold start.** DataStore's first value is
  asynchronous, so a user who chose Dark sees a light frame while the file is
  read. It is named in `SettingsUiState` and queued as docs/07 §7.2 row 1.8-a,
  where a phone can say whether it is visible; the fix, if it is, is a blocking
  first read at startup, which is not worth putting on the main thread
  unmeasured.
- **The platform window theme still follows the *system*, not this preference.**
  `res/values/themes.xml` and `res/values-night/themes.xml` are chosen by
  Android from the night resource qualifier before any Kotlin runs, so with Dark
  chosen on a light phone the window behind Compose, and the system bars, are
  still light. Compose's own `Surface` covers the window, so what is left is the
  startup frame and the bar icons. Row 1.8-c.

## Alternatives considered
- **Proto DataStore.** It would give a typed schema and a compile-time-checked
  default. It also puts the protobuf Gradle plugin, a `.proto` file and a
  generated-source directory into the build for three booleans and an enum, and
  every later preference becomes a schema change. Rejected for now, and it is
  not a one-way door: the interface is `SettingsRepository`, so swapping the
  implementation touches one module. If the preferences ever grow a nested
  structure, revisit.
- **`SharedPreferences`.** Synchronous reads on the main thread, no `Flow`, and
  `apply()` writes that the platform can still be flushing during a crash.
  `Flow` is most of what this step needs -- TC-THEME-01 is a change arriving at a
  composition -- so a wrapper would be rebuilding DataStore badly.
- **The settings in the encrypted Room database (`core:database`, 2.1).**
  Rejected by §3.3 before this step existed and still right: the theme would
  then depend on the Keystore key, so a key that cannot be unwrapped would mean
  an app that cannot pick a colour. It also makes step 1.8 wait for 2.1, which
  is the opposite of what the plan wants from it.
- **`SmsOrganizerTheme(theme: ThemePreference)`, with the preference inside the
  design system.** The module may not see `core:domain`, so this would mean
  `ThemePreference` in `core:model` (which it is) *and* every existing call site
  rewritten from `darkTheme = true` to `theme = ThemePreference.DARK` -- in
  `feature:inbox` and `feature:conversation` among others, which step 1.7d is
  rewriting in parallel. The gain would be one fewer named function; the cost is
  a conflict in four modules and baselines that no longer say what colour they
  are. Rejected.
- **An overload: keep `darkTheme` and add a `ThemePreference` one.** Both have
  defaults for every parameter, so `SmsOrganizerTheme { }` -- which a dozen
  previews and tests write -- stops compiling with an overload-resolution
  ambiguity.
- **Reading the preference in each feature's ViewModel.** Every screen would
  need the repository, every screen could be given a different answer, and the
  screens would recolour one at a time. The theme is one property of the app, so
  it is read once, above the graph.
