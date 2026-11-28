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
include(":android:net")

// Android player client.
include(":android:app")

// Separate Cocos2d-x/C++ Stage 1 POC. It never packages with the existing player app.
include(":android-cocos:libcocos2dx")
include(":android-cocos:app")
