plugins {
    kotlin("jvm")
    id("kore.publish")
}

description = "Kore: checker FIR de argumentos nombrados para Kotlin"

kotlin { jvmToolchain(17) }
java { withSourcesJar() }
publishing {
    publications.create<MavenPublication>("maven") { from(components["java"]) }
}

dependencies {
    compileOnly(libs.kotlin.compiler.embeddable)
    testImplementation(libs.kctfork.core)
    testImplementation(libs.kotlin.test.junit)
}
