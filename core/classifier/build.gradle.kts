import kotlinx.kover.gradle.plugin.dsl.AggregationType
import kotlinx.kover.gradle.plugin.dsl.CoverageUnit

plugins {
    id("smsorganizer.jvm.library")
    alias(libs.plugins.kotlin.serialization)
}

dependencies {
    implementation(projects.core.model)

    // keywords.json is a resource rather than Kotlin so phase 4 can replace it
    // from a signed rule pack without an app release (docs/05 §6).
    implementation(libs.kotlinx.serialization.json)
}

// docs/07-testing.md §1: this module carries the categorisation rules, so it holds
// the project's highest coverage bar. `check` runs koverVerify, so a rule that stops
// being exercised fails the build rather than quietly rotting.
kover {
    reports {
        verify {
            rule("line coverage of the classification rules") {
                bound {
                    minValue = 90
                    coverageUnits = CoverageUnit.LINE
                    aggregationForGroup = AggregationType.COVERED_PERCENTAGE
                }
            }
        }
    }
}

// TC-CL-16 / docs/05 §9. The real labelled corpus is derived from real messages,
// so it lives outside git and CI never sees it: this task is deliberately NOT
// part of `check`, and `test` excludes the class so the ordinary suite does not
// carry a permanent skip.
tasks.test {
    filter.excludeTestsMatching("*CorpusAccuracyTest")
}

tasks.register<Test>("accuracyTest") {
    group = "verification"
    description = "Measures rules-only accuracy against a labelled corpus: -Pcorpus=<path>."

    val testSources = sourceSets.test.get()
    testClassesDirs = testSources.output.classesDirs
    classpath = testSources.runtimeClasspath
    useJUnitPlatform()
    filter.includeTestsMatching("*CorpusAccuracyTest")

    systemProperty("corpus", providers.gradleProperty("corpus").getOrElse(""))
    // The corpus is outside the build, so Gradle cannot tell when it changed.
    outputs.upToDateWhen { false }
    testLogging {
        showStandardStreams = true
        events("passed", "skipped", "failed")
    }
}
