import org.gradle.api.tasks.testing.logging.TestExceptionFormat
import com.android.build.api.dsl.CommonExtension
import org.gradle.api.JavaVersion
import org.gradle.api.Project
import org.gradle.api.artifacts.VersionCatalogsExtension
import org.gradle.api.tasks.testing.Test
import org.gradle.kotlin.dsl.getByType
import org.gradle.kotlin.dsl.withType
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.tasks.KotlinCompile

internal val Project.libs
    get() = extensions.getByType<VersionCatalogsExtension>().named("libs")

internal fun Project.version(alias: String): String =
    libs.findVersion(alias).get().requiredVersion

/**
 * Settings every Android module shares, so compileSdk/minSdk/lint/Java level are
 * defined exactly once (docs/03-code-structure.md §5).
 *
 * Note: AGP 9 dropped the type parameters on [CommonExtension] and `targetSdk`
 * now exists only on application modules, which is why it is set by the
 * application convention plugin instead of here.
 */
internal fun Project.configureAndroid(extension: CommonExtension) {
    with(extension) {
        compileSdk = version("compileSdk").toInt()
        compileSdkMinor = version("compileSdkMinor").toInt()

        defaultConfig.minSdk = version("minSdk").toInt()
        defaultConfig.testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        compileOptions.sourceCompatibility = JavaVersion.VERSION_17
        compileOptions.targetCompatibility = JavaVersion.VERSION_17

        with(lint) {
            // docs/06 §0.1: new code must not add warnings.
            warningsAsErrors = true
            abortOnError = true
            checkDependencies = true
            // Dependency freshness is Renovate's job (docs/10 §7.5), not the build's.
            disable.add("GradleDependency")
            disable.add("AndroidGradlePluginVersion")
            // Hindi and other locales are phase 5 (docs/01 §3).
            disable.add("MissingTranslation")
            // targetSdk is a deliberate decision (docs/01 NFR-6): it moves when Play
            // requires it, after reviewing that release's SMS/notification/background
            // behaviour changes (docs/10 §1.9). Lint must not force it silently.
            disable.add("OldTargetApi")
        }

        testOptions.unitTests.isIncludeAndroidResources = true
        testOptions.unitTests.isReturnDefaultValues = true
        // A failed test's message in the CI log. Without it the log said `AssertionError at File.kt:63` for a screenshot
        // that differed, and the reason (what differed, by how much) was only in the uploaded test report.
        testOptions.unitTests.all { test ->
            test.testLogging {
                events("failed")
                exceptionFormat = TestExceptionFormat.FULL
            }
        }
    }

    configureRobolectricJvmArgs()
    configureKotlinJvmTarget()
}

/**
 * Robolectric emulates Android 16's `ApplicationSharedMemory`, which makes it
 * reach into `FileDescriptor` through `jdk.internal.access.SharedSecrets`. The
 * JDK's module system does not expose that to the unnamed module, so without
 * these two flags every Robolectric test configured for API 36 dies in
 * test-environment setup with "Failed to interact with raw FileDescriptor
 * internals". Set for every Android module so a module that starts using
 * Robolectric does not have to rediscover this (docs/07 §1).
 */
internal fun Project.configureRobolectricJvmArgs() {
    tasks.withType<Test>().configureEach {
        jvmArgs(
            "--add-opens=java.base/java.io=ALL-UNNAMED",
            "--add-exports=java.base/jdk.internal.access=ALL-UNNAMED",
        )
    }
}

/** Keeps every module on the same bytecode level, whether AGP or KGP compiles it. */
internal fun Project.configureKotlinJvmTarget() {
    tasks.withType<KotlinCompile>().configureEach {
        compilerOptions {
            jvmTarget.set(JvmTarget.JVM_17)
            allWarningsAsErrors.set(true)
        }
    }
}
