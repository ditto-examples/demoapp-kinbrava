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
        // SKILL-FINDING SF-011 (see RuneRaidApp.kt): server mode is opt-in, dittoUseServer=true.
        buildConfigField("boolean", "DITTO_USE_SERVER", dittoSetting("dittoUseServer", "DITTO_USE_SERVER").ifEmpty { "false" })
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

    sourceSets.getByName("main") {
        assets.srcDir(rootProject.file("android/player-resources/assets"))
        res.srcDir(rootProject.file("android/player-resources/res"))
    }

    buildFeatures {
        buildConfig = true
        compose = true
    }

    // Plain JVM unit tests of Compose state helpers (CardPictureTest): Android framework calls return defaults.
    testOptions { unitTests.isReturnDefaultValues = true }
}

// Flat android/net view classes count as stable (see the file's header for the rules).
composeCompiler {
    stabilityConfigurationFiles.add(layout.projectDirectory.file("compose-stability.conf"))
    // Compiler reports (stability of every class and composable): ./gradlew :android:app:assembleDebug -PcomposeReports
    if (project.hasProperty("composeReports")) {
        reportsDestination.set(layout.buildDirectory.dir("compose-reports"))
        metricsDestination.set(layout.buildDirectory.dir("compose-reports"))
    }
}

dependencies {
    implementation(project(":shared"))
    // Ditto setup, StreamHub and the table client (brings in Ditto and the Wire messages).
    implementation(project(":android:net"))
    implementation(libs.kotlinx.coroutines.android)

    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.foundation)
    implementation(libs.compose.material3)
    implementation(libs.compose.ui.tooling.preview)
    debugImplementation(libs.compose.ui.tooling)
    implementation(libs.activity.compose)
    implementation(libs.qrcodegen) // prize code QR (StatsScreens.kt)
    implementation(libs.lifecycle.runtime.compose)
    implementation(libs.lifecycle.viewmodel.compose)
    // Plain JVM unit tests (./gradlew :android:app:testDebugUnitTest): a headless Compose runtime, no UI.
    testImplementation("org.jetbrains.kotlin:kotlin-test-junit:${libs.versions.kotlin.get()}")
}
