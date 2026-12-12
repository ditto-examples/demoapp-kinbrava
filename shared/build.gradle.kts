import org.jetbrains.kotlin.gradle.dsl.JvmTarget

// Shared Rune Raid rules engine (Kotlin Multiplatform).
// Pure Kotlin: no Ditto, no UI. Consumed by android-cocos/app and by the Apple apps as the
// static RRShared framework (apple/project.yml runs :shared:embedAndSignAppleFrameworkForXcode).
plugins {
    kotlin("multiplatform")
    alias(libs.plugins.android.kmp.library)
    alias(libs.plugins.kotlin.serialization)
}

// balance/balance.json is the only source of game numbers. Embed it as a Kotlin constant so
// every target (JVM, Android, iOS, macOS) gets the same data with no file or resource loading.
val balanceJson = rootProject.layout.projectDirectory.file("balance/balance.json")
val generateBalance by tasks.registering {
    val input = balanceJson
    val outDir = layout.buildDirectory.dir("generated/balance/kotlin")
    inputs.file(input)
    outputs.dir(outDir)
    doLast {
        val text = input.asFile.readText()
        require(!text.contains("\"\"\"")) { "balance.json must not contain three double quotes in a row" }
        val escaped = text.replace("$", "\${'$'}")
        val file = outDir.get().file("com/ditto/runeraid/rules/EmbeddedBalance.kt").asFile
        file.parentFile.mkdirs()
        file.writeText(
            "// Generated from balance/balance.json by :shared:generateBalance. Do not edit.\n" +
                "package com.ditto.runeraid.rules\n\n" +
                "internal const val EMBEDDED_BALANCE_JSON: String = \"\"\"" + escaped + "\"\"\"\n",
        )
    }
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
        val sdk = when (target.name) {
            "iosArm64" -> "iphoneos"
            "iosSimulatorArm64" -> "iphonesimulator"
            else -> "macosx"
        }
        val rulesDir = layout.buildDirectory.dir("cpp-rules/${target.name}").get().asFile
        val nativeSources = rootProject.file("cpp/rules")
        val buildRules = tasks.register<Exec>("buildRules${target.name.replaceFirstChar { it.uppercase() }}") {
            inputs.dir(nativeSources)
            inputs.dir(rootProject.file("cpp/claims"))
            inputs.file(rootProject.file("tools/build-apple-rules.sh"))
            outputs.file(rulesDir.resolve("librrrules.a"))
            commandLine("bash", rootProject.file("tools/build-apple-rules.sh"), sdk, nativeSources, rulesDir)
        }
        val interop = target.compilations.getByName("main").cinterops.create("arena") {
            definitionFile.set(project.file("src/nativeInterop/cinterop/arena.def"))
            includeDirs(nativeSources.resolve("include"), rootProject.file("cpp/claims/include"))
            extraOpts("-libraryPath", rulesDir.absolutePath)
        }
        tasks.named(interop.interopProcessingTaskName).configure {
            dependsOn(buildRules)
            // cinterop copies this archive into the KLIB consumed by the Apple apps.
            inputs.file(rulesDir.resolve("librrrules.a"))
                .withPropertyName("embeddedRulesArchive")
                .withPathSensitivity(PathSensitivity.NONE)
        }
        target.binaries.framework {
            baseName = "RRShared"
            isStatic = true
        }
    }

    sourceSets {
        jvmMain { kotlin.srcDir("src/jvmAndAndroidMain/kotlin") }
        androidMain { kotlin.srcDir("src/jvmAndAndroidMain/kotlin") }
        commonMain {
            kotlin.srcDir(generateBalance)
            dependencies {
                implementation(libs.kotlinx.serialization.json)
                // The stream messages (Wire, :shared:proto). implementation, not api: they must stay out
                // of the RRShared framework header, where their names (Element, Difficulty, RoomKind, …)
                // would clash with the rules' own and get renamed with a trailing underscore.
                implementation(project(":shared:proto"))
            }
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
        }
    }
}


// Balance simulator: headless raids of bots (docs/superpowers/specs/2026-11-18-demo-bots-design.md).
// ./gradlew :shared:simulate writes docs/balance-sim.md.
tasks.register<JavaExec>("simulate") {
    group = "verification"
    description = "Plays headless bot raids and writes docs/balance-sim.md"
    val main = kotlin.jvm().compilations.getByName("main")
    dependsOn(main.compileTaskProvider)
    classpath = files(main.output.allOutputs, main.runtimeDependencyFiles)
    mainClass.set("com.ditto.runeraid.bot.SimulateKt")
    args(rootProject.file("docs/balance-sim.md").absolutePath)
}

// Arena simulator: headless bot-vs-bot 1v1 duels (docs/superpowers/plans/2026-11-23-pvp-equal-attack-decks.md, Task 2).
// ./gradlew :shared:simulateArena writes docs/arena-sim.md.
tasks.register<JavaExec>("simulateArena") {
    group = "verification"
    description = "Plays headless bot-vs-bot Arena duels and writes docs/arena-sim.md"
    val main = kotlin.jvm().compilations.getByName("main")
    dependsOn(main.compileTaskProvider)
    classpath = files(main.output.allOutputs, main.runtimeDependencyFiles)
    mainClass.set("com.ditto.runeraid.bot.ArenaSimMain")
    args(rootProject.file("docs/arena-sim.md").absolutePath)
}
