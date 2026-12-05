plugins {
    id("kore.jvm-library")
}

description = "Kore: el procesador KSP"

/**
 * No depende de los otros artefactos de Kore: los nombra por su nombre calificado (KoreNames.kt, fase 2).
 */
dependencies {
    implementation(libs.ksp.symbol.processing.api)
    implementation(libs.kotlinpoet)
    implementation(libs.kotlinpoet.ksp)

    testImplementation(libs.kotlin.test.junit)
}
