plugins {
    id("smsorganizer.android.library")
}

android {
    namespace = "app.smsorganizer.core.telephony"
}

dependencies {
    implementation(projects.core.model)
    implementation(projects.core.domain)
    implementation(libs.androidx.core.ktx)
    implementation(libs.kotlinx.coroutines.android)

    // The API-level split in PlatformDefaultSmsAppRepository is exactly the kind
    // of code that only breaks on the API we are not looking at, so it is tested
    // on both ends of the supported range with Robolectric (docs/07 §1, §3.5).
    testImplementation(libs.robolectric)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.turbine)
}
