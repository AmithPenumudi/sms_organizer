plugins {
    id("smsorganizer.android.feature")
    alias(libs.plugins.roborazzi)
}

android {
    namespace = "app.smsorganizer.feature.inbox"
}

dependencies {
    testImplementation(projects.core.testing)

    // Compose tests on the JVM: Robolectric runs the screen, so TC-UI-01 and
    // TC-UI-03 (docs/07 §3.12) fail in CI on every push rather than waiting for
    // an emulator.
    testImplementation(platform(libs.androidx.compose.bom))
    testImplementation(libs.androidx.compose.ui.test.junit4)
    testImplementation(libs.robolectric)
    testImplementation(libs.roborazzi)
    testImplementation(libs.roborazzi.compose)
    testImplementation(libs.roborazzi.junit.rule)
}
