pluginManagement {
    // AGP 8.6.1's R8 cannot read Kotlin 2.2 metadata.
    buildscript {
        repositories { google() }
        dependencies { classpath("com.android.tools:r8:8.10.24") }
    }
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

rootProject.name = "slate"
include(":app")
include(":slate-core")
include(":benchmark")
