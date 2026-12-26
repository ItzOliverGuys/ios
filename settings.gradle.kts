pluginManagement {
    repositories {
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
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

rootProject.name = "tML Pocket Hoster"
include(":app")
// Kotlin Multiplatform core shared by Android and iOS, and the iOS Compose UI.
include(":shared")
include(":composeApp")
// The app's Compose Multiplatform UI (theme, components, screens), used by :app and :composeApp.
include(":sharedUi")
// Desktop (Windows / Linux) Compose Multiplatform app.
include(":desktopApp")
