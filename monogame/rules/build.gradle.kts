plugins {
    kotlin("jvm")
    application
}

kotlin { jvmToolchain(17) }

dependencies {
    testImplementation(kotlin("test"))
    implementation(libs.gson)
    implementation(project(":shared"))
    implementation(project(":shared:proto"))
}

application { mainClass.set("com.ditto.runeraid.desktop.DesktopRulesKt") }

tasks.register<Sync>("stage") {
    dependsOn(tasks.jar)
    from(tasks.jar, configurations.runtimeClasspath)
    into(rootProject.layout.buildDirectory.dir("desktop-rules"))
}
