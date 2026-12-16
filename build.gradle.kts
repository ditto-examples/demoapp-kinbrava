// Root build. Module builds live in android/ and android-cocos/.
//
// AGP 9 uses built-in Kotlin and embeds an older Kotlin Gradle plugin. Following the Ditto
// kotlin-sdk skill (references/setup.md, "Security pins"), select the patched KGP through the
// buildscript classpath instead of applying org.jetbrains.kotlin.android.
buildscript {
    dependencies {
        classpath("org.jetbrains.kotlin:kotlin-gradle-plugin:2.4.21") // keep equal to libs.versions.toml "kotlin"
        // Security fixes for AGP's build-time dependency graph, as in the skill's
        // reference Android project (kotlin-sdk references/reference-projects.md).
        classpath("com.google.guava:guava:33.7.2-jre")
        classpath("org.apache.commons:commons-lang3:3.21.0")
        classpath("org.bitbucket.b_c:jose4j:0.9.7")
        classpath("org.bouncycastle:bcprov-jdk18on:1.86")
        classpath("org.bouncycastle:bcpkix-jdk18on:1.86")
        classpath("org.bouncycastle:bcutil-jdk18on:1.86")
        classpath("org.jdom:jdom2:2.0.6.1")
    }
}

plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.wire) apply false
    alias(libs.plugins.kotlin.serialization) apply false
}

// The host JVM tests and simulators exercise the same native combat rules as the shipped apps.
val rulesHostDir = layout.buildDirectory.dir("rules-jni")
val configureHostRules by tasks.registering(Exec::class) {
    inputs.file("cpp/rules/CMakeLists.txt")
    inputs.file("cpp/sfx/CMakeLists.txt")
    outputs.file(rulesHostDir.map { it.file("CMakeCache.txt") })
    environment("JAVA_HOME", System.getProperty("java.home"))
    commandLine("cmake", "-S", file("cpp/rules"), "-B", rulesHostDir.get().asFile,
        "-DBUILD_SHARED_LIBS=ON", "-DRR_RULES_JNI=ON", "-DBUILD_TESTING=OFF", "-DCMAKE_BUILD_TYPE=Release")
}
val buildHostRules by tasks.registering(Exec::class) {
    dependsOn(configureHostRules)
    inputs.dir("cpp/rules")
    inputs.dir("cpp/claims")
    inputs.dir("cpp/sfx")
    outputs.file(rulesHostDir.map { it.file(System.mapLibraryName("rrrules")) })
    commandLine("cmake", "--build", rulesHostDir.get().asFile, "--config", "Release")
}
subprojects {
    tasks.withType<Test>().configureEach {
        dependsOn(buildHostRules)
        systemProperty("java.library.path", rulesHostDir.get().asFile.absolutePath)
    }
    tasks.withType<JavaExec>().matching { it.name in setOf("simulate", "simulateArena") }.configureEach {
        dependsOn(buildHostRules)
        systemProperty("java.library.path", rulesHostDir.get().asFile.absolutePath)
    }
}
