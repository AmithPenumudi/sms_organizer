plugins {
    id("smsorganizer.android.feature")
    alias(libs.plugins.roborazzi)
}

android {
    namespace = "app.smsorganizer.feature.inbox"
}

dependencies {
    // `BackHandler`, so that back leaves selection mode rather than the screen
    // (TC-SEL-04, step 1.7d). The only thing this module needs from activity.
    implementation(libs.androidx.activity.compose)

    testImplementation(projects.core.testing)
    testImplementation(testFixtures(projects.core.designsystem))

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
