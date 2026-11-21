// The Rune Raid stream messages for Android. Wire generates them in :shared:proto (Kotlin Multiplatform) from
// proto/runeraid/v1/messages.proto (the one source of truth); this module re-exports them and
// keeps the fixture tests. Never hand-write byte formats; never edit the generated code.
//
// Plain Kotlin/JVM so the fixture tests run fast: ./gradlew :android:proto:test
plugins {
    kotlin("jvm")
}

kotlin {
    jvmToolchain(17)
}

dependencies {
    api(project(":shared:proto"))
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
