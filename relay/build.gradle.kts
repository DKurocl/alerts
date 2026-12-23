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
    implementation(libs.gson)
    testImplementation(libs.junit)
    implementation(project(":core:sources"))
    implementation(project(":core:model"))
    implementation("org.xerial:sqlite-jdbc:3.47.2.0")
}

// Every alerts.in.ua location uid, the same list the app uses (scripts/make_regions.py), to find the home raion in their list.
// The settlements the app reads the Air Force with, for the monitoring channels too (villages.txt adds GeoNames' villages, CC BY 4.0).
tasks.processResources { from(rootProject.file("apps/alerts/src/main/assets/regions.txt")); from(rootProject.file("apps/alerts/src/main/assets/places.txt"))
    // The home oblast's outline, for what a target's route says about it (HomeRoute.kt).
    from(rootProject.file("apps/alerts/src/main/assets/map.txt")) }
