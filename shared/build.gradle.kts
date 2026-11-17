import org.jetbrains.kotlin.gradle.dsl.JvmTarget

// Shared Rune Raid rules engine (Kotlin Multiplatform).
// Pure Kotlin: no Ditto, no UI. Consumed by android/app and by the Apple apps as the
// static RRShared framework (apple/project.yml runs :shared:embedAndSignAppleFrameworkForXcode).
plugins {
    kotlin("multiplatform")
    alias(libs.plugins.android.kmp.library)
}

kotlin {

    android {
        namespace = "com.ditto.runeraid.shared"
        compileSdk = libs.versions.android.compileSdk.get().toInt()
        minSdk = libs.versions.android.minSdk.get().toInt()
        compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
    }

    // Plain JVM target so rules tests run fast without an emulator: ./gradlew :shared:jvmTest
    jvm {
        compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
    }

    listOf(iosArm64(), iosSimulatorArm64(), macosArm64()).forEach { target ->
        target.binaries.framework {
            baseName = "RRShared"
            isStatic = true
        }
    }

    sourceSets {
        commonTest.dependencies {
            implementation(kotlin("test"))
        }
    }
}
