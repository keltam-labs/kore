plugins {
    id("kore.kmp-library")
}

description = "Kore: colas por clave para el código generado"

kotlin {
    sourceSets {
        commonMain.dependencies {
            // Usa KoreInternalApi. El plugin ya instala kore en Data.
            implementation(project(":kore"))
            implementation(libs.kotlinx.coroutines.core)
            api(libs.koin.core)
        }
    }
}
