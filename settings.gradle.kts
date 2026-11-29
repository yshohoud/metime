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

rootProject.name = "metime"

include(":shared", ":androidApp")

// Startup benchmark (T103): a test module that drives the app's "benchmark" build.
include(":benchmark")
project(":benchmark").projectDir = file("androidApp/benchmark")
