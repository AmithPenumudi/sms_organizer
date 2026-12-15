# 09. Languages, frameworks and libraries

Status: v1.1 (2026-12-03). Draft v1 checked versions on 2026-12-02; phase 0.1 pinned the exact versions in `gradle/libs.versions.toml` on 2026-12-03 and §2.1 records what was actually resolved. Keep them moving with Renovate/Dependabot.

## 1. Languages

| Where | Language | Why |
|---|---|---|
| App | **Kotlin** | Google's primary Android language; coroutines/Flow fit the async telephony APIs; Compose is Kotlin-only |
| Build scripts | Kotlin DSL (`*.gradle.kts`) | Type-safe, IDE completion |
| Corpus/ML tooling | Python 3 | MediaPipe Model Maker and data scripts are Python |
| Docs | Markdown + Mermaid | Renders on GitHub, diff-able |

Not chosen: Java (more boilerplate, no Compose), Flutter/React Native (default-SMS-app plumbing is all native Android APIs; a cross-platform layer adds a bridge for every one of them and iOS cannot have a default SMS app anyway).

## 2. Build

| Item | Choice (as of 2026-12-02) | Notes |
|---|---|---|
| Android Gradle Plugin | **9.5.3** | Needs Gradle ≥ 9.6.0, JDK 17+. |
| Kotlin | Built into AGP 9 ("built-in Kotlin"); KGP ≥ 2.2.10 | Do **not** apply `org.jetbrains.kotlin.android`; AGP 9 handles Kotlin itself. Compose compiler plugin `org.jetbrains.kotlin.plugin.compose` still applied. |
| Annotation processing | **KSP** (not kapt) | Room compiler runs on KSP. Added in phase 2.1 with Room; note KSP's newest release tracks Kotlin 2.3.x, so check it against the Kotlin version then. |
| DSL | New AGP DSL (`androidComponents` API) | Legacy variant API is removed in AGP 9. |
| compileSdk | **37** (minor 2, i.e. API 37.2) | Forced up from 36: current AndroidX (`compose-ui` 1.13.x, `core` 1.19.x) refuses to be compiled against anything older. Set with `compileSdk = 37` + `compileSdkMinor = 2`. |
| targetSdk | 36 | Unchanged. Raising it opts the app into new runtime behaviour, which for an SMS app has to be reviewed release by release (docs/10 §1.9), so it moves only when Play requires it. Android Lint's `OldTargetApi` is therefore disabled with that reason in the convention plugin. |
| minSdk | 26 (Android 8.0) | Covers nearly all phones in use in India; gives us `NotificationChannel` and Keystore AES-GCM. |
| Version catalog | `gradle/libs.versions.toml` | Single source of versions. |

### 2.1 Versions pinned in phase 0.1 (2026-12-03)

Resolved against Google Maven and Maven Central on the day phase 0.1 landed, and
verified by a green `assembleDebug` + `test` + `lint` + `detekt` + `ktlintCheck`.

| Item | Pinned | Note |
|---|---|---|
| Gradle | 9.9.3 | Current stable; above AGP 9.5.3's 9.6.0 floor. |
| AGP | 9.5.3 | 9.6.0 is still alpha. |
| Kotlin | 2.2.10 | Not a free choice: it is the Kotlin built into AGP 9.5.3, and the Compose compiler plugin must match it. Newer Kotlin (2.5.0 exists) waits for an AGP that bundles it. |
| compileSdk / minor | 37 / 2 | See §2. |
| targetSdk / minSdk | 36 / 26 | Unchanged from draft v1. |
| Java bytecode | 17 | Produced by whichever JDK runs the build (JDK 21 locally and in CI), via `options.release = 17` and Kotlin `jvmTarget = 17`. No second JDK and no toolchain download. |
| Compose BOM | 2026.12.00 | |
| JUnit | 5.14.5 | |
| Truth / Turbine / coroutines | 1.4.5 / 1.2.1 / 1.11.0 | |
| detekt | 1.23.8 | Latest **stable**. `dev.detekt` 2.0.0 is still alpha, so not yet. |
| ktlint | 1.8.0 via ktlint-gradle 14.2.0 | |
| Kover | 0.9.11 | Applied to the JVM modules, where the ≥ 90 % gate applies (docs/07 §1). |
| Robolectric / Roborazzi | 4.17 / 1.81.0 | Added in step 1.2b, the first step with a screen to photograph. Roborazzi needs its Gradle plugin: `./gradlew test` runs the screenshot tests but compares nothing. |
| Macrobenchmark / UIAutomator | 1.5.0 / 2.4.1 | Added in step 1.2d, the first step with a frame budget to prove. `:benchmark` is a `com.android.test` module and needs a phone on USB; an emulator's frame timings measure the host. |
| profileinstaller | 1.4.1 | Not a test library: in the app itself, so a benchmark can ask for a compilation mode instead of measuring whatever ART had cached. |

Deliberately **not** pinned yet, so the catalog never claims a version we do not
use: Room, SQLCipher, KSP, DataStore, WorkManager, Coil, MediaPipe. Each arrives
in the phase that first needs it. Robolectric and Roborazzi arrived in step
1.2b, Macrobenchmark in 1.2d.

## 3. Libraries

| Purpose | Library | Why this one |
|---|---|---|
| UI | Jetpack Compose (BOM) + Material 3 | Modern, declarative, less code than Views |
| Navigation | Navigation Compose (type-safe routes) | Official; URI deep links available if a public entry point is ever wanted, though the notification tap deliberately does not use one (ADR-0007) |
| Lifecycle | `lifecycle-viewmodel-compose`, `lifecycle-runtime-compose` | `collectAsStateWithLifecycle` |
| Async | kotlinx-coroutines + Flow | Standard |
| App DB | **Room** (KSP) | Official ORM, Flow support, migration tooling. Room 3 when stable. |
| DB encryption | **SQLCipher for Android** `net.zetetic:sqlcipher-android` + `androidx.sqlite` | Maintained artifact (4.18 adds Room 3 support); AES-256 |
| Key storage | Android Keystore (platform) | Hardware-backed where available |
| Settings | Jetpack DataStore | Replaces SharedPreferences, async |
| App lock | `androidx.biometric` **1.4.0** | `BiometricPrompt` with a device-credential fallback (FR-P1, step 2.8, ADR-0027). Chosen by building: 1.4.0 compiles against Kotlin 2.2.10 / AGP 9.5.3 with `compileSdk` 37. Needs a `FragmentActivity`, so `MainActivity` extends it. Merges `USE_BIOMETRIC` and `USE_FINGERPRINT` (no `maxSdkVersion`) into the manifest; both are declared and pinned by `ManifestPermissionsTest`, `USE_FINGERPRINT` capped at 28 by the app. |
| Background | WorkManager | Survives process death and reboot; respects Doze |
| ML (phase 2b) | MediaPipe Tasks Text (`com.google.mediapipe:tasks-text`) on LiteRT | Simple text-classifier API; model trained with Model Maker |
| Images in MMS | Coil 3, pinned to **3.4.0** | Small, Compose-native. Added in step 1.5b, which first draws one. Pinned, not latest: Coil 3.5+ depends on `kotlin-stdlib` 2.4.x, whose metadata the Kotlin 2.2.10 compiler (AGP 9.5.3's built-in, see §2.1) cannot read -- the same wall kotlinx-serialization hit below. Revisit when AGP ships Kotlin 2.4. `coil-test` serves a flat colour in place of a decoded image so a screenshot baseline does not depend on a real photo. |
| Backup encryption | **Tink** `com.google.crypto.tink:tink-android`, pinned to **1.24.0** | Added in step 2.7c (ADR-0026) for `AesGcmHkdfStreaming` (AES-256-GCM with HKDF in 4 KiB segments, the last one marked, so a truncated file fails). The key is PBKDF2-HMAC-SHA256 from the platform, not Tink. **Measured cost** (the same commit's `main` against this branch, `assembleBenchmark` and `assembleDebug`): the benchmark APK grows from 10,373,379 to 10,395,187 bytes (**+21.8 KB**, which includes the screen and the cipher), and the unshrunk debug APK from 24,358,976 to 25,740,656 bytes (**+1.38 MB**, the whole library). |
| Contacts/SMS/MMS | Platform APIs (`Telephony`, `SmsManager`, `SubscriptionManager`, `RoleManager`, `ContactsContract`) | No third-party SMS library; reference implementations: Fossify Messages, QKSMS (read for understanding; check licences) |
| DI | Manual `AppContainer` | See ADR-0003; Hilt if it grows |
| Logging | Thin wrapper over `android.util.Log` | No third-party crash/analytics SDK (privacy) |
| Keyword rules (`keywords.json`) | kotlinx-serialization-json, pinned to **1.9.0** | docs/05 §6 keeps the keyword lists in a resource so phase 4 can replace them from a signed rule pack. Pinned, not latest: 1.13.0 pulls `kotlin-stdlib` 2.4.10, whose metadata the Kotlin 2.2.10 compiler (AGP 9.5.3's built-in, see §2.1) cannot read. Revisit when AGP ships Kotlin 2.4. |

## 4. Testing and quality tools

| Purpose | Tool |
|---|---|
| Unit tests | JUnit 5 (JVM modules), JUnit 4 (Android modules), kotlin.test / Truth |
| Coroutines / Flow | kotlinx-coroutines-test, Turbine |
| Android without device | Robolectric |
| Instrumented | AndroidX Test, UiAutomator, Gradle Managed Devices |
| Compose UI | compose-ui-test |
| Screenshots | Roborazzi |
| DB migrations | `room-testing` `MigrationTestHelper` |
| Performance | Macrobenchmark, Baseline Profiles |
| Coverage | Kover |
| Lint/format | Android Lint, ktlint, detekt |
| Leaks | LeakCanary (debug only) |
| CI | GitHub Actions |
| Dependency updates | Renovate or Dependabot |

## 5. Explicitly avoided

| Thing | Reason |
|---|---|
| Firebase Analytics / Crashlytics / any ad SDK | Would send device data off the phone; breaks NFR-1 |
| kapt | Slower, being phased out in AGP 9 |
| `android-database-sqlcipher` (old artifact) | Deprecated in favour of `sqlcipher-android` |
| Copying GPL code (QKSMS) | Would force this app to be GPL; read it, don't copy |
| Cloud ML APIs | Message content would leave the device |

## Sources

- AGP 9.5 release notes and compatibility table: https://developer.android.com/build/releases/gradle-plugin
- AGP 9.0 (built-in Kotlin, new DSL): https://developer.android.com/build/releases/agp-9-0-0-release-notes
- Android roles (SMS role requirements): https://source.android.com/docs/core/permissions/android-roles
- Play policy preview, SMS/Call Log permissions (effective 27 Jan 2027): https://support.google.com/googleplay/android-developer/answer/17225965
- SQLCipher 4.18.0 (Room 3 support): https://www.zetetic.net/blog/2026/08/18/sqlcipher-4.18.0-release/
- SQLCipher for Android: https://github.com/sqlcipher/sqlcipher-android
- MediaPipe text classifier for Android: https://developers.google.com/edge/mediapipe/solutions/text/text_classifier/android
