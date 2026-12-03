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
}
