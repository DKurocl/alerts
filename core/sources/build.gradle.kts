plugins {
    alias(libs.plugins.kotlin.jvm)
}

kotlin { jvmToolchain(17) }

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
