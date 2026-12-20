pluginManagement {
    includeBuild("build-logic")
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
plugins {
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        // AnkiDroid publishes its API only through JitPack.
        maven("https://jitpack.io") {
            content {
                includeGroup("com.github.ankidroid")
                includeGroup("cz.adaptech.tesseract4android")
            }
        }
    }
}

rootProject.name = "Screenlate"

include(":app")
include(":overlay")
include(":core:common")
include(":core:ocr")
include(":core:ocr-mnn")
include(":core:photos")
include(":core:media")
include(":core:anki")
include(":core:translate")
include(":core:ai")
include(":dictionary:api")
include(":dictionary:engine-hoshidicts")
include(":dictionary:render-yomitan")

// Isolated playback/capture packages for the sentence-audio feasibility checks; never shipped with the app.
if (providers.gradleProperty("screenlate.audioProbe").isPresent) {
    include(":tools:audio-probe")
}
