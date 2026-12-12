import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.serialization)
}

val cocosRoot = rootProject.file("android-cocos/build/deps/cocos2d-x")
val dittoCppAar = rootProject.file("android-cocos/build/deps/ditto-cpp/ditto-cpp-release.aar")
val dittoCppPackage = rootProject.file("android-cocos/build/deps/ditto-cpp/package")
val dittoCppExtraJni = rootProject.file("android-cocos/build/deps/ditto-cpp/extra-jni")
val dittoCppSupport = rootProject.file("android-cocos/build/deps/ditto-cpp/support")
val useComposeIdentity = providers.gradleProperty("cocosPlayerUpgrade")
    .map { it.toBooleanStrict() }.orElse(false)
val canonicalAssets = rootProject.file("android/player-resources/assets")
val canonicalFonts = rootProject.file("android/player-resources/res/font")
val dittoProps = Properties().apply {
    val file = rootProject.file("ditto.properties")
    if (file.exists()) file.inputStream().use { load(it) }
}
fun dittoSetting(key: String, env: String): String =
    dittoProps.getProperty(key) ?: System.getenv(env) ?: ""

android {
    namespace = "com.ditto.runeraid.cocos"
    compileSdk = libs.versions.android.compileSdk.get().toInt()
    buildToolsVersion = "36.0.0"
    ndkVersion = "27.3.13750724"

    defaultConfig {
        applicationId = "com.ditto.runeraid.cocos"
        manifestPlaceholders["playerAppLabel"] = "Kinbrava Mesh"
        minSdk = libs.versions.android.minSdk.get().toInt()
        targetSdk = libs.versions.android.targetSdk.get().toInt()
        versionCode = 1
        versionName = "0.1.0-poc"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        buildConfigField("String", "DITTO_DATABASE_ID", "\"${dittoSetting("dittoDatabaseId", "DITTO_DATABASE_ID")}\"")
        buildConfigField("String", "DITTO_CONNECT_URL", "\"${dittoSetting("dittoConnectUrl", "DITTO_CONNECT_URL")}\"")
        buildConfigField("String", "DITTO_DEVELOPMENT_TOKEN", "\"${dittoSetting("dittoDevelopmentToken", "DITTO_DEVELOPMENT_TOKEN")}\"")
        buildConfigField("String", "DITTO_OFFLINE_LICENSE", "\"${dittoSetting("dittoOfflineLicense", "DITTO_OFFLINE_LICENSE")}\"")
        buildConfigField("boolean", "DITTO_USE_SERVER", dittoSetting("dittoUseServer", "DITTO_USE_SERVER").ifEmpty { "false" })
        externalNativeBuild {
            cmake {
                targets += "runeraid_cocos"
                arguments += listOf(
                    "-DCMAKE_FIND_ROOT_PATH=",
                    "-DANDROID_TOOLCHAIN=clang",
                    "-DANDROID_ARM_NEON=TRUE",
                    "-DANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES=ON",
                    "-DCOCOS2DX_ROOT_PATH=${cocosRoot.absolutePath}",
                )
                cppFlags += listOf("-frtti", "-fexceptions", "-fsigned-char")
            }
        }
    }

    flavorDimensions += "networking"
    productFlavors {
        create("cppDitto") {
            ndk { abiFilters += "arm64-v8a" }
            dimension = "networking"
            buildConfigField("boolean", "IS_CPP_DITTO", "true")
            externalNativeBuild {
                cmake {
                    arguments += listOf(
                        "-DANDROID_STL=c++_shared",
                        "-DENABLE_DITTO_CPP=ON",
                        "-DDITTO_CPP_ROOT_PATH=${dittoCppPackage.absolutePath}",
                    )
                }
            }
        }
        create("kotlinDitto") {
            dimension = "networking"
            val supportedAbis = listOf("arm64-v8a", "armeabi-v7a", "x86", "x86_64")
            val targetAbi = providers.gradleProperty("cocosPlayerAbi").orNull
            require(targetAbi == null || targetAbi in supportedAbis) { "Unsupported player ABI: $targetAbi" }
            ndk { abiFilters += targetAbi?.let { listOf(it) } ?: supportedAbis }
            if (useComposeIdentity.get()) {
                applicationId = "com.ditto.runeraid"
                versionCode = 2
                versionName = "0.1.0"
            } else {
                applicationId = "com.ditto.runeraid.player"
                versionName = "0.1.0"
                manifestPlaceholders["playerAppLabel"] = "Kinbrava Cocos"
            }
            buildConfigField("boolean", "IS_CPP_DITTO", "false")
            externalNativeBuild {
                cmake {
                    arguments += "-DENABLE_DITTO_CPP=OFF"
                    // This flavor has one native renderer. Static libc++ keeps its 32-bit ABIs 16 KB aligned.
                    arguments += listOf("-DANDROID_STL=c++_static",
                        "-DCMAKE_SHARED_LINKER_FLAGS=-Wl,-z,max-page-size=16384")
                }
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        buildConfig = true
        prefab = true
    }

    sourceSets {
        if (useComposeIdentity.get()) {
            getByName("kotlinDitto").manifest.srcFile("src/composeUpgrade/AndroidManifest.xml")
        }
        getByName("main") {
            // Package the canonical installed art and font directly; do not maintain a copied asset tree.
            assets.srcDirs(canonicalAssets, canonicalFonts)
        }
        getByName("cppDitto") {
            // The draft AAR omits libdittoffi.so even though libditto.so has a DT_NEEDED entry for it.
            jniLibs.srcDir(dittoCppExtraJni)
        }
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }

    buildTypes {
        release {
            // Stage 1A measures the native toolchain, not R8. Release optimization is a later gate.
            isMinifyEnabled = false
            isShrinkResources = false
        }
    }
}

// The native Ditto SDK is an opt-in experiment; Kotlin networking is the player default.
androidComponents.beforeVariants(androidComponents.selector().withFlavor("networking" to "cppDitto")) { variant ->
    variant.enable = dittoCppAar.isFile || providers.gradleProperty("includeCppDitto").orNull == "true" ||
        gradle.startParameter.taskNames.any { it.contains("cppDitto", ignoreCase = true) }
}

dependencies {
    implementation(project(":android-cocos:libcocos2dx"))
    implementation(project(":android:core"))
    implementation(project(":shared"))
    implementation(project(":shared:proto"))
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.qrcodegen)
    "cppDittoImplementation"(files(dittoCppAar))
    "cppDittoImplementation"(fileTree(dittoCppSupport) { include("*.aar") })
    "cppDittoImplementation"("org.jetbrains.kotlin:kotlin-reflect:${libs.versions.kotlin.get()}")
    "cppDittoImplementation"(libs.kotlinx.coroutines.android)
    "kotlinDittoImplementation"(project(":android:net"))
    "kotlinDittoImplementation"(libs.kotlinx.coroutines.android)
    // Local AAR file dependencies do not carry the draft's implementation metadata.
    implementation("org.jetbrains.kotlin:kotlin-stdlib:${libs.versions.kotlin.get()}")
    implementation("androidx.core:core:1.9.0")
    androidTestImplementation("androidx.test:runner:1.7.0")
    testImplementation("org.jetbrains.kotlin:kotlin-test-junit:${libs.versions.kotlin.get()}")
    // The real org.json for JVM tests (Android's is a stub there): page snapshots and the sound tests read them.
    testImplementation("org.json:json:20240303")
}
