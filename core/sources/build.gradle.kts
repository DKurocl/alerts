plugins {
    alias(libs.plugins.kotlin.jvm)
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin { compilerOptions { jvmTarget = org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17 } }

dependencies {
    implementation(project(":core:model"))
    testImplementation(libs.junit)
    // Only to check Html.kt and Json.kt against the libraries they replaced.
    testImplementation(libs.jsoup)
    testImplementation(libs.gson)
}

sourceSets.test {
    resources.srcDir(rootProject.file("testdata"))
}
