plugins {
    id("smsorganizer.android.library")
    id("smsorganizer.android.compose")
}

android {
    namespace = "app.smsorganizer.core.designsystem"
}

dependencies {
    // The shared components draw model types: a SIM in the composer's picker, a
    // contact in the avatar. `core:model` is data classes with no dependencies
    // of its own (docs/03 §1), so this adds nothing to what a feature already
    // has -- it is what lets a component take a `Sim` instead of a shape of its
    // own that every screen would have to map to.
    implementation(projects.core.model)
}
