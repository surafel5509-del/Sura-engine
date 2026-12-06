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

rootProject.name = "SuraEngine"

include(
    ":core",
    ":editor",
    ":ai",
    ":build-pipeline",
    ":runtime-gdx",
    ":android"
)
