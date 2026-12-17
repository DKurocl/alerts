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
    // The UI is English: library strings in the other 80-odd languages only filled resources.arsc, which ships uncompressed.
    androidResources { localeFilters += "en" }
    packaging {
        // Licence texts, Kotlin's reflection tables and library version stamps: nothing in the app reads them at run time.
        resources.excludes += listOf("META-INF/androidx/**/LICENSE.txt", "META-INF/*.version", "kotlin/**/*.kotlin_builtins", "kotlin/*.kotlin_builtins")
    }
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
    implementation(platform(libs.firebase.bom))
    implementation(libs.firebase.messaging)
    implementation(libs.genai.prompt)
    constraints { implementation(libs.fragment) }
    implementation(libs.play.coroutines)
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
