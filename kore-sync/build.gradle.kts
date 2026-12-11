plugins {
    id("kore.kmp-library")
}

description = "Kore: colas por clave para el código generado"

kotlin {
    sourceSets {
        commonMain.dependencies {
            // CallQueues y el módulo de Koin llevan KoreInternalApi.
            api(project(":kore-annotations"))
            implementation(libs.kotlinx.coroutines.core)
            api(libs.koin.core)
        }
    }
}
