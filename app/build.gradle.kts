plugins {
    id("smsorganizer.android.application")
    id("smsorganizer.android.compose")
    // Navigation Compose's type-safe routes are @Serializable (docs/03 §3.4).
    alias(libs.plugins.kotlin.serialization)
}

android {
    namespace = "app.smsorganizer"

    // Only for `BuildConfig.DEBUG`, which gates the cold-open stage timings (step 2.8k).
    buildFeatures.buildConfig = true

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

        // What :benchmark drives (docs/07 §3.23, ADR-0006). Release-like, so the
        // numbers mean something, but with three deliberate differences:
        //
        //  - its own applicationId, because this build serves fabricated
        //    messages and must never be mistaken for the real app or hold the
        //    SMS role;
        //  - the debug key, because an unsigned APK cannot be installed and the
        //    release key is deliberately absent from the repo;
        //  - profileable, which is what lets Macrobenchmark read frame timings
        //    out of a non-debuggable process.
        create("benchmark") {
            initWith(getByName("release"))
            applicationIdSuffix = ".benchmark"
            signingConfig = signingConfigs.getByName("debug")
            isProfileable = true
            // A library module has no `benchmark` build type of its own, so tell
            // AGP which of theirs to use.
            matchingFallbacks += listOf("release")
        }
    }

    // One copy of the "no fake data here" stubs for the two real build types,
    // rather than an identical file in each. The `benchmark` build type gets its
    // own src/benchmark/ copy instead, so the generator that fabricates 10,000
    // messages is compiled into that APK and no other (ADR-0006).
    sourceSets {
        getByName("debug").kotlin.directories.add("src/noBenchmarkData/kotlin")
        getByName("release").kotlin.directories.add("src/noBenchmarkData/kotlin")
        // `MigrationTestHelper` reads the committed schemas from the test APK's assets (EncryptedMigrationTest).
        getByName("androidTest").assets.directories.add(rootProject.file("core/database/schemas").path)
    }
}

// The debug-only SMS injector must not be in any build but debug (step 2.8g, ADR-0035). `DebugOnlyBoundaryTest` reads the source; this
// reads the BUILT APK, after the build that would ship it: `assembleBenchmark` (which the gate builds) and `assembleRelease`. It fails
// the build, and exits 2 (not 0) when it found no APK to look at, so a check that looked at nothing is not a pass.
listOf("benchmark" to "Benchmark", "release" to "Release").forEach { (buildType, suffix) ->
    val verify =
        tasks.register<Exec>("verifyNoDebugTools$suffix") {
            group = "verification"
            description =
                "Fails if the $buildType APK carries the debug-only SMS injector (tools/check-no-debug-tools.py)."
            commandLine(
                "python3",
                "-I",
                rootProject.file("tools/check-no-debug-tools.py").path,
                layout.buildDirectory
                    .dir("outputs/apk/$buildType")
                    .get()
                    .asFile.path,
            )
        }
    tasks.matching { it.name == "assemble$suffix" }.configureEach { finalizedBy(verify) }
}

// `DebugOnlyBoundaryTest` reads the repository's SOURCE TEXT, which Gradle does not know is an input of the
// test: a leak that changes no bytecode (a comment, a string in a file R8 drops) left them UP-TO-DATE and green. Declaring the sources
// as inputs makes them re-run when any source file changes. (docs/07 §7.4: a stale result is not a pass.)
tasks.withType<Test>().configureEach {
    inputs
        .files(
            rootProject.fileTree(rootDir) {
                include("**/src/**/*.kt", "**/src/**/*.kts", "**/src/**/*.xml", "**/src/**/*.pro")
                exclude("**/build/**", "**/.gradle/**")
            },
        ).withPropertyName("repositorySourceText")
        .withPathSensitivity(PathSensitivity.RELATIVE)
}

dependencies {
    implementation(projects.core.model)
    implementation(projects.core.domain)
    implementation(projects.core.classifier)
    implementation(projects.core.data)
    implementation(projects.core.datastore)
    implementation(projects.core.database)
    implementation(projects.core.telephony)
    implementation(projects.core.notifications)
    implementation(projects.core.designsystem)

    implementation(projects.feature.inbox)
    implementation(projects.feature.conversation)
    implementation(projects.feature.compose)
    implementation(projects.feature.search)
    implementation(projects.feature.onboarding)
    implementation(projects.feature.settings)

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    // The app lock's prompt (FR-P1, step 2.8). Needs a FragmentActivity, which MainActivity now is.
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.kotlinx.coroutines.android)
    // The first scan runs as a WorkManager worker (docs/02 §3.3, step 2.2).
    implementation(libs.androidx.work.runtime)
    implementation(libs.kotlinx.serialization.json)

    // Lets a benchmark ask for a compilation mode rather than measuring
    // whatever ART had cached from the last run (docs/07 §3.23).
    implementation(libs.androidx.profileinstaller)

    // `SmsOrganizerAppTheme` is the composition root's one job in FR-U1: read
    // the preference, hand the design system a Boolean. TC-THEME-01 is a
    // Robolectric Compose test of exactly that, in this module, because this is
    // where the reading happens (docs/07 §3.22).
    testImplementation(projects.core.testing)
    testImplementation(platform(libs.androidx.compose.bom))
    testImplementation(libs.androidx.compose.ui.test.junit4)

    // Robolectric parses this module's *merged* manifest, which is the only place
    // the four role components and the permission list exist as one unit. That is
    // what TC-ROLE-01 checks, so it has to be an app-module test (docs/07 §3.5).
    testImplementation(libs.robolectric)
    testImplementation(libs.turbine)

    // TC-ROLE-02/03 need a real device: the SMS role can only be granted and
    // revoked by `cmd role`, which has no Robolectric equivalent (docs/07 §3.5).
    androidTestImplementation(libs.androidx.test.junit)
    androidTestImplementation(libs.androidx.test.core)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.truth)
    // The migration on the real SQLCipher, which only a device or an emulator can load (docs/07 §3.10).
    androidTestImplementation(libs.room.testing)
    androidTestImplementation(libs.sqlcipher.android)
}
