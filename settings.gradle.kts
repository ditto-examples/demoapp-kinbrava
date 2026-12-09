pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "rune-raid"

// Kotlin Multiplatform rules engine shared by Android and the Apple apps.
include(":shared")
include(":shared:proto")

// Stream messages generated from proto/ (Wire), used by the Android app from Phase 3.
include(":android:proto")
include(":android:core")
include(":android:net")

// Apple and shared-only builds can run without downloading the Android renderer.
val cocosBootstrapped =
    file("android-cocos/build/deps/cocos2d-x/cocos/platform/android/java/AndroidManifest.xml").isFile
val cocosRequested = gradle.startParameter.taskNames.any { it.contains("android-cocos") }
if (cocosBootstrapped || cocosRequested) {
    include(":android-cocos:libcocos2dx")
    include(":android-cocos:app")
}

include(":monogame:rules")
