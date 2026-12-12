plugins {
    id("smsorganizer.android.library")
    alias(libs.plugins.ksp)
}

android {
    namespace = "app.smsorganizer.core.database"
}

android {
    // MigrationTestHelper reads the committed schema JSON as test assets (docs/04 §5).
    sourceSets
        .getByName("test")
        .assets.directories
        .add("$projectDir/schemas")
}

ksp {
    // docs/04 §5: the schema JSON is committed, so a schema change shows up in
    // review and MigrationTest has a version to migrate from.
    arg("room.schemaLocation", "$projectDir/schemas")
}

dependencies {
    implementation(projects.core.model)
    api(libs.room.runtime)
    implementation(libs.room.ktx)
    ksp(libs.room.compiler)
    implementation(libs.sqlcipher.android)
}

// Robolectric cannot load SQLCipher's native library, so the Room tests here
// run on Android's own SQLite through the same builder the app uses. They say
// UNENCRYPTED in their names and prove nothing about encryption (docs/07 §3.10).
dependencies {
    testImplementation(libs.room.testing)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
    testImplementation(libs.kotlinx.coroutines.test)
}
