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

rootProject.name = "DeepKey"
include(
    ":core-contract",
    ":engine",
    ":keyboard-host",
    ":packs:en-qwerty",
    ":packs:zh-qwerty",
    ":packs:zh-t9",
    ":app",
)
