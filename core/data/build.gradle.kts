plugins {
    id("smsorganizer.android.library")
}

android {
    namespace = "app.smsorganizer.core.data"
}

dependencies {
    implementation(projects.core.domain)
    implementation(projects.core.database)
    implementation(projects.core.telephony)
    implementation(libs.kotlinx.coroutines.android)
}
