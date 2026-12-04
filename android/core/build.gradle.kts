// Pure-Kotlin models, state types, and presentation/networking helpers shared by
// :android:net (Ditto Kotlin SDK) and :android-cocos:app (both cppDitto and kotlinDitto).
// No Android framework types and no Ditto SDK types live here.
plugins {
    kotlin("jvm")
}

kotlin {
    jvmToolchain(17)
}

dependencies {
    api(project(":shared"))
    api(project(":android:proto"))
    api(libs.kotlinx.coroutines.core)
    implementation(libs.kotlinx.serialization.json)
    testImplementation(kotlin("test-junit"))
}
