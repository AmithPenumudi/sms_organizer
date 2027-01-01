plugins {
    id("smsorganizer.android.feature")
    alias(libs.plugins.roborazzi)
}

android {
    namespace = "app.smsorganizer.feature.compose"
}

dependencies {
    // The system contact picker's result (step 2.44).
    implementation(libs.androidx.activity.compose)

    testImplementation(projects.core.testing)
    testImplementation(testFixtures(projects.core.designsystem))

    // Compose tests on the JVM, as in feature:inbox and feature:conversation
    // (docs/07 §3.12).
    testImplementation(platform(libs.androidx.compose.bom))
    testImplementation(libs.androidx.compose.ui.test.junit4)
    testImplementation(libs.robolectric)
    testImplementation(libs.roborazzi)
    testImplementation(libs.roborazzi.compose)
    testImplementation(libs.roborazzi.junit.rule)
}
