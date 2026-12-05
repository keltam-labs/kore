plugins {
    id("kore.kmp-library")
}

description = "Kore: @Api y @KtorfitInstance para registrar APIs de Ktorfit en Koin"

kotlin {
    sourceSets {
        commonMain.dependencies {
            api(project(":kore"))
            api(libs.ktorfit.lib)
        }
    }
}
