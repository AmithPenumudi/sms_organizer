plugins {
    id("smsorganizer.jvm.library")
}

dependencies {
    api(projects.core.model)
    implementation(projects.core.classifier)
    // api, not implementation: every repository here returns a Flow, so a
    // consumer that cannot see coroutines cannot use this module.
    api(libs.kotlinx.coroutines.core)

    testImplementation(projects.core.testing)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.turbine)
}
