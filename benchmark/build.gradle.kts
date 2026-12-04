plugins {
    // No Kotlin plugin: AGP 9 brings its own, as it does for every other module
    // here (none of the convention plugins applies one either).
    alias(libs.plugins.android.test)
}

android {
    namespace = "app.smsorganizer.benchmark"
    compileSdk =
        libs.versions.compileSdk
            .get()
            .toInt()
    compileSdkMinor =
        libs.versions.compileSdkMinor
            .get()
            .toInt()

    defaultConfig {
        // Higher than the app's minSdk 26 on purpose: `FrameTimingMetric` reads
        // frame durations the platform only reports from API 29. A benchmark
        // that silently measured nothing on an older phone would be worse than
        // one that refuses to install there.
        minSdk = 29
        targetSdk =
            libs.versions.targetSdk
                .get()
                .toInt()
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildTypes {
        // Matches the app's build type of the same name, which is what this
        // module drives (ADR-0006).
        create("benchmark") {
            // The instrumentation APK itself; the app under test stays
            // non-debuggable and profileable, which is what gives real numbers.
            isDebuggable = true
        }
    }

    // This module builds an APK that instruments another one, so it has to say
    // which.
    targetProjectPath = ":app"
    experimentalProperties["android.experimental.self-instrumenting"] = true
}

// There is nothing to measure in a debug or release variant of a benchmark, and
// building them would make `./gradlew build` compile this module three times.
androidComponents {
    beforeVariants(selector().all()) { variant ->
        variant.enable = variant.buildType == "benchmark"
    }
}

dependencies {
    implementation(libs.androidx.benchmark.macro.junit4)
    implementation(libs.androidx.test.junit)
    implementation(libs.androidx.test.runner)
    implementation(libs.androidx.test.uiautomator)
    implementation(libs.junit4)
}
