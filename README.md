# sms_organizer

A private, on-device SMS organizer for Android (India first). It is a full default SMS app that sorts every message into **Personal**, **Transactional** and **Promotional**, handles OTPs, and never sends message content off the phone. Built as a replacement for Microsoft SMS Organizer, which is being retired.

**Status:** phase 0.1 done — the project skeleton, all modules, the quality gates and CI are in place and the app launches. Next up is phase 0.2, the classifier core. See [`docs/06-implementation-plan.md`](docs/06-implementation-plan.md).

The design in [`docs/`](docs/) is the ground truth; code must follow it, and changes to the design are made in `docs/` first.

## Design documents

| # | Document | What it answers |
|---|---|---|
| 01 | [Requirements and scope](docs/01-requirements.md) | What we build, for whom, what "done" means |
| 02 | [High-level architecture](docs/02-architecture.md) | Components, how they talk, key flows (receive, send, onboarding) |
| 03 | [Code structure](docs/03-code-structure.md) | Modules, packages, interfaces, DI, navigation, conventions |
| 04 | [Data storage](docs/04-data-storage.md) | Where messages live, app DB schema, encryption, migrations |
| 05 | [Classification](docs/05-classification.md) | DLT header rules, OTP extraction, scoring, ML fallback, accuracy |
| 06 | [Implementation plan](docs/06-implementation-plan.md) | Phase-by-phase, component-by-component steps with exit criteria |
| 07 | [Testing](docs/07-testing.md) | Unit, integration, UI, regression strategy and the test case catalog |
| 08 | [Debugging](docs/08-debugging.md) | How to build, run, inject test SMS, inspect data, fix misclassifications |
| 09 | [Tech stack](docs/09-tech-stack.md) | Languages, frameworks, libraries and why |
| 10 | [Best practices](docs/10-best-practices.md) | Rules for platform, privacy, code, tests, UI, git |
| — | [Decision records](docs/adr/README.md) | Why key choices were made |

## Building

Needs a JDK 17 or newer (JDK 21 is what CI uses) and an Android SDK with
`platforms;android-37.2` and `build-tools;37.0.0`. Point `ANDROID_HOME` at the
SDK, or put `sdk.dir=/path/to/sdk` in `local.properties` (not committed).

```bash
./gradlew assembleDebug    # debug APK in app/build/outputs/apk/debug/
./gradlew check            # unit tests + ktlint + detekt + Android Lint, all modules
```

`check` is the one command to run before pushing; CI runs the same work split
across three jobs (`build`, `test`, `lint`). `assembleRelease` deliberately
produces an *unsigned* APK: the release keystore lives outside the repo.

`python3 tools/check-module-boundaries.py` enforces the module dependency rules
in [`docs/03-code-structure.md`](docs/03-code-structure.md) §1.

[`tools/corpus/`](tools/corpus/README.md) turns an SMS export into an anonymised
CSV for labelling, and checks the labels. Standard-library Python, no install.
Real and anonymised corpora stay outside git, always.

## Quick facts

- Kotlin 2.2.10, Jetpack Compose, minSdk 26, targetSdk 36, compileSdk 37.2, AGP 9.5.3, Gradle 9.9.3.
- Messages stay in Android's SMS store; our encrypted DB (Room + SQLCipher) only stores categories, OTPs and overrides.
- v1 is sideloaded on one phone; built to Google Play rules so it can be published later.
