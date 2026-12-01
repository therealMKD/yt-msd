// yt-msd phone client - the Android app and the Qt-free protocol layer it is built on.
//
// `:protocol` is plain Kotlin/JVM: it is the phone's copy of `yt_msd.sync.wire` and `yt_msd.sync.protocol`,
// and every check in it runs on this desktop with no phone and no emulator. `:app` is the window on top of it.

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
        maven { url = uri("https://chaquo.com/maven") }
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        maven { url = uri("https://chaquo.com/maven") }
    }
}

rootProject.name = "yt-msd-phone"
include(":protocol")
include(":app")
// The harness - `doctor`, `avd`, `wire`, `sync`, `check`, `desktop`, `emulator`, `phone-scratch`. It is a
// plain JVM module that runs the other two, and it is in the build so that its own compile is the check
// that it says what it claims to say: a harness that is not compiled is a harness whose every command is
// unproven, which is what the 28 Nov voice note had to say about it.
include(":harness")

