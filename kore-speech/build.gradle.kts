plugins {
    id("kore.kmp-library")
}

description = "Kore: dictado y turnos de voz multiplataforma"

kotlin {
    applyDefaultHierarchyTemplate()

    sourceSets {
        val webMain = maybeCreate("webMain").apply { dependsOn(getByName("commonMain")) }
        val webTest = maybeCreate("webTest").apply { dependsOn(getByName("commonTest")) }
        getByName("jsMain").dependsOn(webMain)
        getByName("wasmJsMain").dependsOn(webMain)
        getByName("jsTest").dependsOn(webTest)
        getByName("wasmJsTest").dependsOn(webTest)

        commonMain.dependencies {
            api(libs.kotlinx.coroutines.core)
        }
    }
}
