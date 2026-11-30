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
    implementation(libs.gson)
    implementation(libs.okhttp)
    implementation(libs.jsoup)
    testImplementation(libs.junit)
}

sourceSets.test {
    resources.srcDir(rootProject.file("testdata"))
}
