plugins {
    id("smsorganizer.android.application")
    id("smsorganizer.android.compose")
}

android {
    namespace = "app.smsorganizer"

    defaultConfig {
        applicationId = "app.smsorganizer"
        versionCode = 1
        versionName = "0.1.0"
    }

    buildTypes {
        debug {
            // Lets a debug build sit next to a release build on the phone
            // (docs/03 §5); only one of them can be the default SMS app.
            applicationIdSuffix = ".debug"
            isMinifyEnabled = false
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
            // Deliberately no signingConfig. The release keystore lives outside
            // the repo (docs/10 §2.4) and is wired up when a release is first
            // installed on the phone. Falling back to the debug key here would
            // produce an installable APK signed with a throwaway key, which a
            // properly signed build could then never upgrade.
        }
    }
}

dependencies {
    implementation(projects.core.model)
    implementation(projects.core.domain)
    implementation(projects.core.classifier)
    implementation(projects.core.data)
    implementation(projects.core.database)
    implementation(projects.core.telephony)
    implementation(projects.core.notifications)
    implementation(projects.core.designsystem)

    implementation(projects.feature.inbox)
    implementation(projects.feature.conversation)
    implementation(projects.feature.compose)
    implementation(projects.feature.onboarding)
    implementation(projects.feature.settings)

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.kotlinx.coroutines.android)
}
