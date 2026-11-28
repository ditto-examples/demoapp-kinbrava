plugins {
    alias(libs.plugins.android.library)
}

val cocosRoot = rootProject.file("android-cocos/build/deps/cocos2d-x")

android {
    namespace = "org.cocos2dx.lib"
    compileSdk = libs.versions.android.compileSdk.get().toInt()

    defaultConfig {
        minSdk = libs.versions.android.minSdk.get().toInt()
    }

    buildFeatures {
        aidl = true
    }

    sourceSets {
        getByName("main") {
            manifest.srcFile(cocosRoot.resolve("cocos/platform/android/java/AndroidManifest.xml"))
            java.srcDir(cocosRoot.resolve("cocos/platform/android/java/src"))
            aidl.srcDir(cocosRoot.resolve("cocos/platform/android/java/src"))
        }
    }
}

dependencies {
    implementation(fileTree(cocosRoot.resolve("cocos/platform/android/java/libs")) { include("*.jar") })
}
