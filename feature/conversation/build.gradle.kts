plugins {
    id("smsorganizer.android.feature")
    alias(libs.plugins.roborazzi)
}

android {
    namespace = "app.smsorganizer.feature.conversation"
}

dependencies {
    // `BackHandler`, so back leaves selection mode rather than the thread
    // (TC-SEL-04, step 1.7d).
    implementation(libs.androidx.activity.compose)

    // Draws an MMS's images from their `content://mms/part/{id}` uris (docs/09
    // §2). Only this feature needs it: the inbox shows a snippet, not a picture.
    implementation(libs.coil.compose)

    testImplementation(projects.core.testing)
    testImplementation(testFixtures(projects.core.designsystem))

    // Compose tests on the JVM, as in feature:inbox (docs/07 §3.12).
    testImplementation(platform(libs.androidx.compose.bom))
    testImplementation(libs.androidx.compose.ui.test.junit4)
    testImplementation(libs.robolectric)
    testImplementation(libs.roborazzi)
    testImplementation(libs.roborazzi.compose)
    testImplementation(libs.roborazzi.junit.rule)

    // A fake image loader, so a screenshot of an image MMS is the same picture
    // on every machine (docs/07 §3.12).
    testImplementation(libs.coil.test)
}
