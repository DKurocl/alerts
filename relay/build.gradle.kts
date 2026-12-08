plugins {
    alias(libs.plugins.kotlin.jvm)
    application
}

kotlin { compilerOptions { jvmTarget = org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17 } }
java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

application {
    mainClass = "ua.olex.alerts.relay.RegionalCollectorKt"
    applicationDefaultJvmArgs = listOf("-Xms12m", "-Xmx56m", "-XX:+UseSerialGC", "-XX:ActiveProcessorCount=1")
}

dependencies {
    implementation(project(":core:sources"))
    implementation(project(":core:model"))
    implementation(libs.gson)
    implementation("com.google.auth:google-auth-library-oauth2-http:1.33.1")
    testImplementation(libs.junit)
    implementation("org.xerial:sqlite-jdbc:3.47.2.0")
}
