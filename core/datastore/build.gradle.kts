plugins {
    id("smsorganizer.android.library")
}

android {
    namespace = "app.smsorganizer.core.datastore"
}

dependencies {
    // The interface this module implements, and the enum it stores. docs/03 §1:
    // `core:datastore` may see `core:model` and `core:domain`, like the other
    // two modules that implement a domain interface over an Android API
    // (`core:telephony`, `core:notifications`).
    implementation(projects.core.model)
    implementation(projects.core.domain)

    // Preferences DataStore and not Proto (ADR-0013): a handful of independent
    // scalars, with no protobuf toolchain in the build to hold them.
    implementation(libs.androidx.datastore.preferences)

    // The persistence test builds a DataStore over a temporary directory and
    // then builds a second one over the same file, which is what "survives a
    // restart" means off a device (TC-THEME-02, docs/07 §3.22).
    testImplementation(libs.kotlinx.coroutines.test)
}
