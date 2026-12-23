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

rootProject.name = "ScrollGuard"
include(":app")

// Stand-in feeds for automatic tests. Never part of the app people install.
if (providers.gradleProperty("emulator").isPresent) {
    include(":fakefeed")
    project(":fakefeed").projectDir = file("testing/fakefeed")
}
