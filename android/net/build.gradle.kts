// Ditto setup and the StreamHub Data Streams wrapper for Android (Phase 3).
// The Kotlin twin of apple/Packages/RRNet. No UI here.
plugins {
    // AGP 9 uses built-in Kotlin: do NOT apply org.jetbrains.kotlin.android (Ditto kotlin-sdk skill).
    alias(libs.plugins.android.library)
}

android {
    namespace = "com.ditto.runeraid.net"
    compileSdk = libs.versions.android.compileSdk.get().toInt()
    defaultConfig {
        minSdk = libs.versions.android.minSdk.get().toInt()
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    // Pure-Kotlin models, state types, and presentation/networking helpers shared with cppDitto.
    api(project(":android:core"))
    // Generated stream messages (Wire), from proto/runeraid/v1/messages.proto.
    api(project(":android:proto"))
    // Align the SDK's transitive telemetry modules with the tracestate DoS fix (Ditto kotlin-sdk skill).
    api(enforcedPlatform(libs.opentelemetry.bom))
    api(libs.ditto.kotlin)
    implementation(libs.kotlinx.coroutines.android)
    // Animated monster descriptions (MonsterAnimation.parse): the JSON tree API only, no compiler plugin.
    implementation(libs.kotlinx.serialization.json)
    // Card costs and names for the player screen and autoplay (balance/balance.json).
    api(project(":shared"))
    // Plain JVM unit tests (./gradlew :android:net:testDebugUnitTest).
    testImplementation("org.jetbrains.kotlin:kotlin-test-junit:${libs.versions.kotlin.get()}")
}
