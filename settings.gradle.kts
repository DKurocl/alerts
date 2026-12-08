pluginManagement {
    repositories {
        maven("https://maven-central.storage-download.googleapis.com/maven2/")
        google()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositories {
        maven("https://maven-central.storage-download.googleapis.com/maven2/")
        google()
    }
}
rootProject.name = "Alerts"
include(":app", ":benchmark", ":family", ":core:model", ":core:sources", ":core:data")
project(":app").projectDir = file("apps/alerts")
include(":relay")
