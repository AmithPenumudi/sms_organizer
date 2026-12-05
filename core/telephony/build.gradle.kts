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
    // Step 1.3d builds `IncomingSms` out of real PDUs and hands it to
    // `ProcessIncomingSms`, so its tests need the fakes that use case is
    // tested against (docs/03 §1: test code may depend on core:testing).
    testImplementation(projects.core.testing)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.turbine)
}
