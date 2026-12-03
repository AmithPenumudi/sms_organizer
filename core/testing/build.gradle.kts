plugins {
    id("smsorganizer.jvm.library")
}

// Fakes and fixtures for the JVM modules. Android fakes (Robolectric helpers)
// get their own module when phase 1 needs them (docs/03 §1).
dependencies {
    api(projects.core.model)
    api(projects.core.domain)
    implementation(projects.core.classifier)
    implementation(libs.kotlinx.coroutines.test)
}
