plugins {
    id("kore.kmp-library")
}

description = "Kore: dictado y turnos de voz multiplataforma"

kotlin {
    sourceSets {
        commonMain.dependencies {
            api(libs.kotlinx.coroutines.core)
        }
    }
}
