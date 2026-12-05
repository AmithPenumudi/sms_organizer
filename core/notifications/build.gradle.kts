plugins {
    id("smsorganizer.android.library")
}

android {
    namespace = "app.smsorganizer.core.notifications"
}

dependencies {
    implementation(projects.core.model)
    implementation(projects.core.domain)
    implementation(libs.androidx.core.ktx)

    // What a notification is built from -- channel, style, action, small icon --
    // is only observable through the platform's own NotificationManager, so the
    // tests post real notifications into Robolectric's shade and read them back
    // (docs/07 §3.7). A fake manager would assert that this module calls itself.
    testImplementation(projects.core.testing)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
    testImplementation(libs.kotlinx.coroutines.test)
}
