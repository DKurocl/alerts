plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.ksp)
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
    implementation(libs.room.runtime)
    ksp(libs.room.compiler)
    implementation(libs.datastore.preferences)
    implementation(libs.coroutines)
}
