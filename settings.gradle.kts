pluginManagement {
    includeBuild("build-logic")
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode = RepositoriesMode.FAIL_ON_PROJECT_REPOS
    repositories {
        google()
        mavenCentral()
    }
}

// Lets module build files write `projects.core.model` instead of `project(":core:model")`,
// so a typo in a module path is a compile error.
enableFeaturePreview("TYPESAFE_PROJECT_ACCESSORS")

rootProject.name = "sms_organizer"

// Module list and the rules about who may depend on whom: docs/03-code-structure.md §1.
include(":app")

// Pure Kotlin/JVM
include(":core:model")
include(":core:classifier")
include(":core:domain")
include(":core:testing")

// Android
include(":core:database")
include(":core:telephony")
include(":core:data")
include(":core:notifications")
// User preferences, on Jetpack DataStore (step 1.8, FR-U1, ADR-0013).
include(":core:datastore")
include(":core:designsystem")

// Features
include(":feature:inbox")
include(":feature:conversation")
include(":feature:search")
include(":feature:compose")
include(":feature:onboarding")
include(":feature:settings")

// Not a library and not shipped: a com.android.test project that drives the
// app from outside its process to measure it (docs/07 §3.23).
include(":benchmark")

// :ml is created in phase 2.4, :tools/corpus is Python (phase 0.3) and not a Gradle module.
