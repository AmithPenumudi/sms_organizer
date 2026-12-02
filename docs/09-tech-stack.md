# 09. Languages, frameworks and libraries

Status: draft v1 (2026-12-02). Versions were checked on 2026-12-02; pin the exact latest stable versions in `gradle/libs.versions.toml` when phase 0.1 starts, and update them with Renovate/Dependabot.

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
| Android Gradle Plugin | **9.5.x** (Oct 2026, latest line) | Needs Gradle ≥ 9.6.0, JDK 17+, build-tools 36. |
| Kotlin | Built into AGP 9 ("built-in Kotlin"); KGP ≥ 2.2.10 | Do **not** apply `org.jetbrains.kotlin.android`; AGP 9 handles Kotlin itself. Compose compiler plugin `org.jetbrains.kotlin.plugin.compose` still applied. |
| Annotation processing | **KSP** (not kapt) | Room compiler runs on KSP. |
| DSL | New AGP DSL (`androidComponents` API) | Legacy variant API is removed in AGP 9. |
| compileSdk / targetSdk | 36 | AGP 9.5 supports up to API 37; move target when Play requires it. |
| minSdk | 26 (Android 8.0) | Covers nearly all phones in use in India; gives us `NotificationChannel` and Keystore AES-GCM. |
| Version catalog | `gradle/libs.versions.toml` | Single source of versions. |

## 3. Libraries

| Purpose | Library | Why this one |
|---|---|---|
| UI | Jetpack Compose (BOM) + Material 3 | Modern, declarative, less code than Views |
| Navigation | Navigation Compose (type-safe routes) | Official, works with deep links from notifications |
| Lifecycle | `lifecycle-viewmodel-compose`, `lifecycle-runtime-compose` | `collectAsStateWithLifecycle` |
| Async | kotlinx-coroutines + Flow | Standard |
| App DB | **Room** (KSP) | Official ORM, Flow support, migration tooling. Room 3 when stable. |
| DB encryption | **SQLCipher for Android** `net.zetetic:sqlcipher-android` + `androidx.sqlite` | Maintained artifact (4.18 adds Room 3 support); AES-256 |
| Key storage | Android Keystore (platform) | Hardware-backed where available |
| Settings | Jetpack DataStore | Replaces SharedPreferences, async |
| Background | WorkManager | Survives process death and reboot; respects Doze |
| ML (phase 2b) | MediaPipe Tasks Text (`com.google.mediapipe:tasks-text`) on LiteRT | Simple text-classifier API; model trained with Model Maker |
| Images in MMS | Coil 3 | Small, Compose-native |
| Contacts/SMS/MMS | Platform APIs (`Telephony`, `SmsManager`, `SubscriptionManager`, `RoleManager`, `ContactsContract`) | No third-party SMS library; reference implementations: Fossify Messages, QKSMS (read for understanding; check licences) |
| DI | Manual `AppContainer` | See ADR-0003; Hilt if it grows |
| Logging | Thin wrapper over `android.util.Log` | No third-party crash/analytics SDK (privacy) |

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
