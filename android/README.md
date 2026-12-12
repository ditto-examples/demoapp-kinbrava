# Android

Open the repository root in Android Studio. The Android player is the `:android-cocos:app` module. Select its `kotlinDittoDebug` build variant to run the player.

`:android:core` contains the Android models, C++ rules bindings, and host-side tests. `:android:net` connects the player to Ditto. `:android:proto` generates the Kotlin messages from `proto/runeraid/v1/messages.proto` and checks their bytes against the shared fixtures.

Run `./gradlew :android:core:test :android:proto:test` for the host-side checks. See [the Cocos player guide](../android-cocos/README.md) for renderer setup and device builds.
