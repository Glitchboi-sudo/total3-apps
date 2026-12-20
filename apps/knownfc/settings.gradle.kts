pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}
rootProject.name = "knownfc"
include(":app")

// Shared with the other Total 3 apps: the client for the device's printer and card readers.
include(":posil")
project(":posil").projectDir = file("../../shared/posil")
