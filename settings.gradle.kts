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
        // Second's Bark SDK (UniFFI Kotlin/Android bindings)
        maven {
            url = uri("https://gitlab.com/api/v4/projects/78057981/packages/maven")
            content { includeGroup("tech.second.bark") }
        }
    }
}

rootProject.name = "Dosh"
include(":app")
