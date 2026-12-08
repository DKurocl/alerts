plugins {
    alias(libs.plugins.android)
    alias(libs.plugins.compose)
    alias(libs.plugins.baselineprofile)
}
if (file("google-services.json").isFile) {
    apply(plugin = "com.google.gms.google-services")
}
android {
    namespace = "ua.olex.alerts"
    compileSdk { version = release(37) { minorApiLevel = 1 } }
    defaultConfig {
        applicationId = "ua.olex.alerts"
        minSdk = 35
        targetSdk = 37
        ndk { abiFilters += "arm64-v8a" }
        val code = (System.getenv("GITHUB_RUN_NUMBER") ?: "1").toLong() + 0
        require(code in 1..2100000000)
        versionCode = code.toInt()
        versionName = code.toString()
    }
    buildFeatures { compose = true }
    testOptions { unitTests.isIncludeAndroidResources = true }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
        }
    }
    lint {
        warningsAsErrors = true
        // Builds use the canonical dependency pins and target the owner's arm64 Pixel.
        disable += setOf(
            "NewerVersionAvailable", "AndroidGradlePluginVersion", "GradleDependency",
            "ChromeOsAbiSupport",
        )
    }
}
dependencies {
    implementation(platform("com.google.firebase:firebase-bom:35.2.0"))
    implementation("com.google.firebase:firebase-messaging")
    constraints { implementation("androidx.fragment:fragment:1.8.9") }
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-play-services:1.11.0")
    implementation(project(":family"))
    implementation(project(":core:data"))
    implementation(project(":core:model"))
    implementation(project(":core:sources"))
    implementation(libs.work.runtime)
    implementation(libs.coroutines)
    implementation(libs.profileinstaller)
    baselineProfile(project(":benchmark"))
    implementation(platform(libs.compose.bom))
    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.work.testing)
    testImplementation(platform(libs.compose.bom))
    testImplementation(libs.compose.ui.test.junit4)
    debugImplementation(libs.compose.ui.test.manifest)
}

baselineProfile {
    automaticGenerationDuringBuild = false
    saveInSrc = true
    filter { include("ua.olex.alerts.**") }
}
