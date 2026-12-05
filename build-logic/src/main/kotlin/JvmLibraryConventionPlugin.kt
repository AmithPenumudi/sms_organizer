import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.api.plugins.JavaPluginExtension
import org.gradle.api.tasks.compile.JavaCompile
import org.gradle.api.tasks.testing.Test
import org.gradle.api.JavaVersion
import org.gradle.kotlin.dsl.configure
import org.gradle.kotlin.dsl.dependencies
import org.gradle.kotlin.dsl.withType

/**
 * Pure Kotlin/JVM module: no Android on the classpath at all, which is what makes
 * "the classifier cannot import Android" a compile error rather than a rule
 * (docs/03-code-structure.md §1).
 *
 * Bytecode targets Java 17 (same as the Android modules) but is produced by
 * whatever JDK runs the build, so neither CI nor a developer needs a second JDK.
 */
class JvmLibraryConventionPlugin : Plugin<Project> {
    override fun apply(target: Project) = with(target) {
        pluginManager.apply("org.jetbrains.kotlin.jvm")
        pluginManager.apply("org.jetbrains.kotlinx.kover")

        extensions.configure<JavaPluginExtension> {
            sourceCompatibility = JavaVersion.VERSION_17
            targetCompatibility = JavaVersion.VERSION_17
        }

        tasks.withType<JavaCompile>().configureEach {
            options.release.set(17)
        }

        configureKotlinJvmTarget()

        dependencies {
            add("testImplementation", platform(libs.findLibrary("junit5-bom").get()))
            add("testImplementation", libs.findLibrary("junit5-jupiter").get())
            add("testImplementation", libs.findLibrary("truth").get())
            add("testRuntimeOnly", libs.findLibrary("junit5-platform-launcher").get())
        }

        // Truth depends on JUnit 4, which would otherwise put `org.junit.Test` on
        // the test compile classpath of a module that runs `useJUnitPlatform()`.
        // Such a test compiles and is then silently never run: no failure, no
        // skip, no entry in the XML report. Dropping it from the compile
        // classpath turns that into a compile error. Runtime keeps the jar, so
        // anything inside Truth that reaches for JUnit 4 still finds it.
        configurations.named("testCompileClasspath") {
            exclude(mapOf("group" to "junit", "module" to "junit"))
        }

        tasks.withType<Test>().configureEach {
            useJUnitPlatform()
            testLogging { showStandardStreams = false }
        }
    }
}
