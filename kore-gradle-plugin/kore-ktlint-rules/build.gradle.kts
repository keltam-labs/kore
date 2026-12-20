plugins {
    kotlin("jvm")
    id("kore.publish")
}

description = "Kore: formatting rules for ktlint"

kotlin { jvmToolchain(17) }
java { withSourcesJar() }
publishing {
    publications.create<MavenPublication>("maven") { from(components["java"]) }
}

dependencies {
    // The formatter's class loader supplies the APIs, standard rules and embedded compiler.
    compileOnly(libs.ktlint.core)
    compileOnly(libs.ktlint.standard)
    compileOnly(libs.ktlint.provider)
    testImplementation(libs.ktlint.core)
    testImplementation(libs.ktlint.provider)
    testImplementation(libs.ktlint.engine)
    testImplementation(libs.ktlint.standard)
    testImplementation(libs.kotlin.test.junit)
    // ktlint logs through SLF4J. A no-op backend suffices for tests.
    testRuntimeOnly(libs.slf4j.nop)
}

// Changes to the style guide or sample also invalidate the reference test result.
tasks.test {
    val repo = rootProject.projectDir.parentFile
    inputs.file(repo.resolve(".editorconfig"))
    inputs.dir(repo.resolve("samples/desktop/feature/notes/src/main/kotlin/com/keltam/kore/sample/notes"))
}
