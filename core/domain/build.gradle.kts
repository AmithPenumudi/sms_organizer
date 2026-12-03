plugins {
    id("smsorganizer.jvm.library")
}

dependencies {
    api(projects.core.model)
    implementation(projects.core.classifier)
    implementation(libs.kotlinx.coroutines.core)
}
