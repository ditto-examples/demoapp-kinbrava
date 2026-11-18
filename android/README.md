# Android

**Don't open this folder in Android Studio.** Open the repo root (the folder above this one, which has `settings.gradle.kts`).

`android/app` is the Gradle module `:android:app` in the root build. It depends on the `:shared` module, and its versions and plugins come from the root `gradle/libs.versions.toml` and `build.gradle.kts`. Opened on its own, Studio finds no Gradle settings and the sync fails.

After opening the root and syncing, choose the `android.app` run configuration, pick a device, and press Run.
