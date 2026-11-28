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
val canonicalAssets = rootProject.file("android/app/src/main/assets")
val canonicalFonts = rootProject.file("android/app/src/main/res/font")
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
        minSdk = libs.versions.android.minSdk.get().toInt()
        targetSdk = libs.versions.android.targetSdk.get().toInt()
        versionCode = 1
        versionName = "0.1.0-poc"

        buildConfigField("String", "DITTO_DATABASE_ID", "\"${dittoSetting("dittoDatabaseId", "DITTO_DATABASE_ID")}\"")
        buildConfigField("String", "DITTO_CONNECT_URL", "\"${dittoSetting("dittoConnectUrl", "DITTO_CONNECT_URL")}\"")
        buildConfigField("String", "DITTO_DEVELOPMENT_TOKEN", "\"${dittoSetting("dittoDevelopmentToken", "DITTO_DEVELOPMENT_TOKEN")}\"")
        buildConfigField("String", "DITTO_OFFLINE_LICENSE", "\"${dittoSetting("dittoOfflineLicense", "DITTO_OFFLINE_LICENSE")}\"")
        buildConfigField("boolean", "DITTO_USE_SERVER", dittoSetting("dittoUseServer", "DITTO_USE_SERVER").ifEmpty { "false" })
        ndk { abiFilters += "arm64-v8a" }
        externalNativeBuild {
            cmake {
                targets += "runeraid_cocos"
                arguments += listOf(
                    "-DCMAKE_FIND_ROOT_PATH=",
                    "-DANDROID_STL=c++_shared",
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
            dimension = "networking"
            buildConfigField("boolean", "IS_CPP_DITTO", "true")
            externalNativeBuild {
                cmake {
                    arguments += listOf(
                        "-DENABLE_DITTO_CPP=ON",
                        "-DDITTO_CPP_ROOT_PATH=${dittoCppPackage.absolutePath}",
                    )
                }
            }
        }
        create("kotlinDitto") {
            dimension = "networking"
            applicationIdSuffix = ".kotlin"
            buildConfigField("boolean", "IS_CPP_DITTO", "false")
            externalNativeBuild {
                cmake {
                    arguments += listOf("-DENABLE_DITTO_CPP=OFF")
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

dependencies {
    implementation(project(":android-cocos:libcocos2dx"))
    implementation(project(":shared"))
    implementation(project(":shared:proto"))
    implementation(libs.kotlinx.serialization.json)
    if (!dittoCppAar.isFile) {
        throw GradleException(
            "Missing ${dittoCppAar}. Run android-cocos/tools/bootstrap.py --ditto-aar <path> first.",
        )
    }
    "cppDittoImplementation"(files(dittoCppAar))
    "cppDittoImplementation"(fileTree(dittoCppSupport) { include("*.aar") })
    "cppDittoImplementation"("org.jetbrains.kotlin:kotlin-reflect:${libs.versions.kotlin.get()}")
    "kotlinDittoImplementation"(project(":android:net"))
    "kotlinDittoImplementation"(libs.kotlinx.coroutines.android)
    // Local AAR file dependencies do not carry the draft's implementation metadata.
    implementation("org.jetbrains.kotlin:kotlin-stdlib:${libs.versions.kotlin.get()}")
    implementation("androidx.core:core:1.9.0")
    testImplementation("org.jetbrains.kotlin:kotlin-test-junit:${libs.versions.kotlin.get()}")
    // Test-only golden parity with the production layout; never linked into the cppDitto APK.
    testImplementation(project(":android:net"))
}
