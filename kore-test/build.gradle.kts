plugins {
    id("kore.kmp-library")
}

description = "Kore: el soporte para testear un KoreViewModel (runKoreTest, awaitIdle, awaitUiState)"

kotlin {
    sourceSets {
        commonMain.dependencies {
            api(project(":kore"))
            // api: runKoreTest devuelve el TestResult de runTest y su bloque recibe un TestScope.
            api(libs.kotlinx.coroutines.test)
        }
    }
}
