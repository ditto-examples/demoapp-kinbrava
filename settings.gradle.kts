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

// Android player client.
include(":android:app")
