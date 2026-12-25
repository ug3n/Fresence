pluginManagement {
    includeBuild("build-logic")
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

plugins {
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}

dependencyResolutionManagement {
    repositoriesMode = RepositoriesMode.FAIL_ON_PROJECT_REPOS
    repositories {
        google()
        mavenCentral()
        exclusiveContent {
            forRepository { ivy("https://nodejs.org/dist") { patternLayout { artifact("v[revision]/[artifact](-v[revision]-[classifier]).[ext]") }; metadataSources { artifact() } } }
            filter { includeGroup("org.nodejs") }
        }
        exclusiveContent {
            forRepository { ivy("https://github.com/yarnpkg/yarn/releases/download") { patternLayout { artifact("v[revision]/[artifact](-v[revision]).[ext]") }; metadataSources { artifact() } } }
            filter { includeGroup("com.yarnpkg") }
        }
        exclusiveContent {
            forRepository { ivy("https://github.com/WebAssembly/binaryen/releases/download") { patternLayout { artifact("version_[revision]/[module]-version_[revision]-[classifier].[ext]") }; metadataSources { artifact() } } }
            filter { includeGroup("com.github.webassembly") }
        }
    }
}

rootProject.name = "fresence"
fun module(name: String, dir: String) {
    include(":$name")
    project(":$name").projectDir = file(dir)
}

module("model", "engine/model")
module("demo", "engine/demo")
module("core", "engine/core")
module("design", "ui/design")
module("media", "ui/media")
module("card", "ui/card")
module("screens", "ui/screens")
module("webDemo", "apps/web")
module("androidApp", "apps/android")
module("desktopApp", "apps/desktop")
module("baselineprofile", "apps/android/baselineprofile")
module("watchdog", "testing/watchdog")
module("architecture", "testing/architecture")

if (file("ui/render/src/render").isDirectory) module("desktopRender", "ui/render")
