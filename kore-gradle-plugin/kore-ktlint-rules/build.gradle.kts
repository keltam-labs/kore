plugins {
    kotlin("jvm")
    id("kore.publish")
}

description = "Kore: reglas de formato para ktlint"

kotlin { jvmToolchain(17) }
java { withSourcesJar() }
publishing {
    publications.create<MavenPublication>("maven") { from(components["java"]) }
}

dependencies {
    // El classloader del formateador aporta las API, las reglas estándar y el compilador embebido.
    compileOnly(libs.ktlint.core)
    compileOnly(libs.ktlint.standard)
    compileOnly(libs.ktlint.provider)
    testImplementation(libs.ktlint.core)
    testImplementation(libs.ktlint.provider)
    testImplementation(libs.ktlint.engine)
    testImplementation(libs.ktlint.standard)
    testImplementation(libs.kotlin.test.junit)
    // El motor de ktlint registra con SLF4J; en los tests basta un backend mudo.
    testRuntimeOnly(libs.slf4j.nop)
}

// Los cambios al estilo o al sample también invalidan el resultado del test de referencia.
tasks.test {
    val repo = rootProject.projectDir.parentFile
    inputs.file(repo.resolve(".editorconfig"))
    inputs.dir(repo.resolve("samples/desktop/feature/notes/src/main/kotlin/com/keltam/kore/sample/notes"))
}
