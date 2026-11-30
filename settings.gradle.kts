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

// Android player client.
include(":android:app")

// Separate Cocos2d-x/C++ Stage 1 POC. Included when bootstrapped (android-cocos/tools/bootstrap.py)
// or explicitly requested on the Gradle command line; never packages with the existing player app.
val cocosBootstrapped =
    file("android-cocos/build/deps/cocos2d-x/cocos/platform/android/java/AndroidManifest.xml").isFile &&
        file("android-cocos/build/deps/ditto-cpp/ditto-cpp-release.aar").isFile
val cocosRequested = gradle.startParameter.taskNames.any { it.contains("android-cocos") }
if (cocosBootstrapped || cocosRequested) {
    include(":android-cocos:libcocos2dx")
    include(":android-cocos:app")
}
