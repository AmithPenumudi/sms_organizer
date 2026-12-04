plugins {
    id("smsorganizer.android.library")
}

android {
    namespace = "app.smsorganizer.core.data"
}

dependencies {
    api(projects.core.model)
    implementation(projects.core.domain)
    implementation(projects.core.database)
    implementation(projects.core.telephony)
    implementation(libs.kotlinx.coroutines.android)

    // The repository's whole job is column names, cursor handling and the two
    // date units, so its tests go through a real ContentResolver and a real
    // Cursor against a fake provider (docs/07 §3.6).
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.turbine)
}
