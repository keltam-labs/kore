plugins {
    id("kore.kmp-library")
}

description = "Kore: las anotaciones y el runtime MVI (KoreViewModel, UiState, UiIntent, UiEffect, UiSubstate)"

kotlin {
    sourceSets {
        commonMain.dependencies {
            api(libs.kotlinx.coroutines.core)
            api(libs.androidx.lifecycle.viewmodel)
            api(libs.androidx.lifecycle.viewmodel.savedstate)
            // api: el registro en Koin que genera kore-compiler los usa en el módulo de quien usa Kore.
            api(libs.koin.core)
            api(libs.koin.core.viewmodel)
        }
    }
}
