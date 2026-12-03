plugins {
    id("smsorganizer.android.library")
}

android {
    namespace = "app.smsorganizer.core.database"
}

dependencies {
    implementation(projects.core.model)
}
