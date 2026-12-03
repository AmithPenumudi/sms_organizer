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
