plugins {
    id("kore.kmp-library")
}

description = "Kore: el soporte para testear un KoreViewModel (runKoreTest, awaitIdle, awaitCondition, collectUiEffects)"

kotlin {
    // En JS, el módulo se llamaría `kore-kore-test`, el mismo nombre que el bundle de los tests de `:kore` (que
    // dependen de este artefacto): el archivo de uno pisaba al del otro y `:kore:jsBrowserTest` no encontraba tests.
    js {
        outputModuleName.set("kore-test")
    }
    sourceSets {
        commonMain.dependencies {
            api(project(":kore"))
            // api: runKoreTest devuelve el TestResult de runTest y su bloque recibe un TestScope.
            api(libs.kotlinx.coroutines.test)
        }
    }
}
