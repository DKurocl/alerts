plugins {
    alias(libs.plugins.android.library)
}

android {
    namespace = "ua.olex.alerts.data"
    compileSdk { version = release(37) { minorApiLevel = 1 } }
    defaultConfig { minSdk = 35 }
    lint { warningsAsErrors = true }
}

dependencies {
    implementation(project(":core:model"))
    implementation(project(":core:sources"))
}
