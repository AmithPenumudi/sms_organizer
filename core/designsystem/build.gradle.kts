plugins {
    id("smsorganizer.android.library")
    id("smsorganizer.android.compose")
}

android {
    namespace = "app.smsorganizer.core.designsystem"

    // `captureWhenDrawn`, the one way a screenshot test captures (docs/07 §3.12): shared by every feature's tests
    // through test fixtures, so that it is written and tested once.
    testFixtures { enable = true }
}

dependencies {
    testFixturesImplementation(platform(libs.androidx.compose.bom))
    testFixturesImplementation(libs.androidx.compose.ui.test.junit4)
    testFixturesImplementation(libs.roborazzi)
    testFixturesImplementation(libs.roborazzi.compose)

    // The shared components draw model types: a SIM in the composer's picker, a
    // contact in the avatar. `core:model` is data classes with no dependencies
    // of its own (docs/03 §1), so this adds nothing to what a feature already
    // has -- it is what lets a component take a `Sim` instead of a shape of its
    // own that every screen would have to map to.
    implementation(projects.core.model)

    // `String.toUri`, which `lint`'s `UseKtx` asks for where the contacts
    // hand-off would otherwise call `Uri.parse` (step 1.7c). Declared rather
    // than inherited: it resolved in the debug variant through some other
    // module's transitive classpath and **not** in release, so
    // `:app:assembleBenchmark` was the step that caught it -- docs/07 §5's
    // point about running the whole gate, one variant further along. The same
    // explicit dependency `core:notifications` and `core:telephony` declare.
    implementation(libs.androidx.core.ktx)

    // The clipboard helper writes through a real `ClipboardManager`, and the
    // API-33 guard on the sensitive flag is only visible from a test that can
    // choose the API level it runs at (docs/07 §3.16). The screens that call it
    // are tested on Robolectric too, but a guard repeated above is a guard
    // nothing below is checking -- step 1.6a's lesson.
    testImplementation(libs.robolectric)

    // `isDarkTheme` is a @Composable read of the configuration, so the only
    // thing that can test it is a composition (docs/07 §3.22, TC-THEME-01 and
    // TC-THEME-03). Robolectric lets that run on every push.
    testImplementation(platform(libs.androidx.compose.bom))
    testImplementation(libs.androidx.compose.ui.test.junit4)
}
