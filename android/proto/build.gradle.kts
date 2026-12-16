// Android stream messages and cross-language fixture checks both use proto/runeraid/v1/messages.proto.
plugins {
    kotlin("jvm")
    alias(libs.plugins.wire)
}

kotlin {
    jvmToolchain(17)
}

wire {
    sourcePath { srcDir(rootProject.file("proto")) }
    kotlin {}
}

dependencies {
    api(libs.wire.runtime)
    testImplementation(kotlin("test-junit"))
    testImplementation(libs.wire.gson.support)
    testImplementation(libs.gson)
}

val fixturesDir = rootProject.file("proto/fixtures")
tasks.test {
    // Fixtures are written by tools/fixturegen (Swift); this checks Kotlin against the same bytes.
    systemProperty("runeraid.fixtures", fixturesDir.absolutePath)
    inputs.dir(fixturesDir).withPropertyName("fixtures")
}
