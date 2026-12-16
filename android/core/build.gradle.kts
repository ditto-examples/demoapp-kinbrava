// Android game models, presentation helpers, and JNI bindings for the C++ rules.
// The same JVM artifact drives the host-side tests and both Cocos network flavors.
plugins {
    kotlin("jvm")
    alias(libs.plugins.kotlin.serialization)
}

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
            "// Generated from balance/balance.json by :android:core:generateBalance. Do not edit.\n" +
                "package com.ditto.runeraid.rules\n\n" +
                "internal const val EMBEDDED_BALANCE_JSON: String = \"\"\"" + escaped + "\"\"\"\n",
        )
    }
}

kotlin {
    jvmToolchain(17)
    sourceSets.main { kotlin.srcDir(generateBalance) }
}

dependencies {
    api(project(":android:proto"))
    api(libs.kotlinx.coroutines.core)
    implementation(libs.kotlinx.serialization.json)
    testImplementation(kotlin("test-junit"))
}

// Both simulators play the native rules through the same Android bindings used by the phone.
mapOf(
    "simulate" to ("com.ditto.runeraid.bot.SimulateKt" to "balance-sim.md"),
    "simulateArena" to ("com.ditto.runeraid.bot.ArenaSimMain" to "arena-sim.md"),
).forEach { (taskName, simulator) ->
    tasks.register<JavaExec>(taskName) {
        group = "verification"
        dependsOn(tasks.testClasses)
        classpath = sourceSets.test.get().runtimeClasspath
        mainClass.set(simulator.first)
        args(rootProject.file("docs/${simulator.second}").absolutePath)
    }
}
