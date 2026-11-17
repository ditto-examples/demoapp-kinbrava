import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    // AGP 9 uses built-in Kotlin: do NOT apply org.jetbrains.kotlin.android (Ditto kotlin-sdk skill).
    alias(libs.plugins.kotlin.compose)
}

// Ditto credentials: ditto.properties at the repo root (git-ignored; copy ditto.properties.example)
// or environment variables. Never commit real values.
val dittoProps = Properties().apply {
    val file = rootProject.file("ditto.properties")
    if (file.exists()) file.inputStream().use { load(it) }
}
fun dittoSetting(key: String, env: String): String =
    dittoProps.getProperty(key) ?: System.getenv(env) ?: ""

android {
    namespace = "com.ditto.runeraid.android"
    // Ditto 5.x AARs require compileSdk >= 36; current AndroidX (Compose BOM 2026.09) requires 37.
    compileSdk = libs.versions.android.compileSdk.get().toInt()

    defaultConfig {
        applicationId = "com.ditto.runeraid"
        minSdk = libs.versions.android.minSdk.get().toInt()
        targetSdk = libs.versions.android.targetSdk.get().toInt()
        versionCode = 1
        versionName = "0.0.1"

        buildConfigField("String", "DITTO_DATABASE_ID", "\"${dittoSetting("dittoDatabaseId", "DITTO_DATABASE_ID")}\"")
        buildConfigField("String", "DITTO_CONNECT_URL", "\"${dittoSetting("dittoConnectUrl", "DITTO_CONNECT_URL")}\"")
        buildConfigField("String", "DITTO_DEVELOPMENT_TOKEN", "\"${dittoSetting("dittoDevelopmentToken", "DITTO_DEVELOPMENT_TOKEN")}\"")
        buildConfigField("String", "DITTO_OFFLINE_LICENSE", "\"${dittoSetting("dittoOfflineLicense", "DITTO_OFFLINE_LICENSE")}\"")
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        buildConfig = true
        compose = true
    }
}

dependencies {
    implementation(project(":shared"))

    // Align the SDK's transitive telemetry modules with the tracestate DoS fix (Ditto kotlin-sdk skill).
    implementation(enforcedPlatform(libs.opentelemetry.bom))
    // KMP root module; Gradle resolves the -android variant. No ditto-binaries needed on Android.
    implementation(libs.ditto.kotlin)
    implementation(libs.kotlinx.coroutines.android)

    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.foundation)
    implementation(libs.compose.material3)
    implementation(libs.compose.ui.tooling.preview)
    debugImplementation(libs.compose.ui.tooling)
    implementation(libs.activity.compose)
    implementation(libs.lifecycle.runtime.compose)
    implementation(libs.lifecycle.viewmodel.compose)
}
