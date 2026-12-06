plugins {
    id("kore.jvm-library")
}

description = "Kore: el procesador KSP"

/**
 * No depende de los otros artefactos de Kore: los nombra por su nombre calificado (KoreNames.kt). Los tests sí
 * compilan contra el `kore` real (su variante de escritorio), para que un nombre desfasado falle aquí.
 */
dependencies {
    implementation(libs.ksp.symbol.processing.api)
    implementation(libs.kotlinpoet)
    implementation(libs.kotlinpoet.ksp)

    testImplementation(libs.kotlin.test.junit)
    testImplementation(libs.kctfork.ksp)
    testImplementation(project(":kore"))
    testImplementation(project(":kore-ktorfit"))
}
