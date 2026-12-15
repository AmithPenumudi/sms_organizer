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
    // The passphrase-encrypted export (step 2.7c, ADR-0026): AES-GCM/HKDF streaming. docs/09.
    implementation(libs.tink.android)

    // The repository's whole job is column names, cursor handling and the two
    // date units, so its tests go through a real ContentResolver and a real
    // Cursor against a fake provider (docs/07 §3.6).
    // `BlockedLookupFailureTest` runs the real receive use case over the real
    // repository, which needs the fakes for everything else (docs/03 §1: test
    // code may depend on core:testing).
    testImplementation(projects.core.testing)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.turbine)
}
