plugins {
    // No Kotlin plugin: AGP 9 brings its own, as it does for every other module
    // here (none of the convention plugins applies one either).
    alias(libs.plugins.android.test)
}

android {
    // NOT `app.smsorganizer.benchmark`: that is the applicationId of the app
    // variant this module drives, and a test APK takes its own applicationId
    // from the namespace. Two APKs cannot share one -- installing the second
    // replaces the first, and the benchmark then has nothing to measure.
    namespace = "app.smsorganizer.macrobenchmark"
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

            // An unsigned APK cannot be installed: adb rejects it with
            // INSTALL_PARSE_FAILED_NO_CERTIFICATES. A `com.android.test` module
            // does not debug-sign a build type it did not define itself, so
            // this has to be said out loud -- the app says the same thing for
            // its own benchmark variant.
            signingConfig = signingConfigs.getByName("debug")

            // Resolving the app to install drags in its library modules, and
            // none of them has a `benchmark` build type -- only debug and
            // release. Without this, every `:core:*` and `:feature:*` fails to
            // resolve with "No matching variant". The app declares the same
            // fallback for its own dependencies; this one is for the graph this
            // module resolves.
            matchingFallbacks += listOf("release")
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
