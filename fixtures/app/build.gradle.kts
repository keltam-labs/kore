// Un módulo de prueba del procesador (ver fixtures/README.md): no se publica.
plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.android.kotlin.multiplatform.library)
    alias(libs.plugins.ksp)
    alias(libs.plugins.compose.multiplatform)
    alias(libs.plugins.compose.compiler)
    id("kore.kmp-fixture")
}

kotlin {
    sourceSets {
        commonMain.dependencies {
            implementation(project(":kore"))
            implementation(project(":fixtures:feature"))
            implementation(project(":kore-networking"))
            implementation(project(":kore-compose"))
            implementation(libs.compose.material3)
        }
        commonTest.dependencies {
            implementation(libs.kotlin.test)
            implementation(project(":kore-test"))
            implementation(libs.ktor.client.mock)
        }
    }
}

dependencies {
    // El procesador corre una sola vez, sobre commonMain. En un proyecto que usa Kore publicado:
    // add("kspCommonMainMetadata", libs.kore.compiler)
    add("kspCommonMainMetadata", project(":kore-compiler"))
}

// El plugin de Compose exige un binario ejecutable en js y wasmJs para correr ahí tests de UI. Este módulo no los
// tiene (los tests que dibujan Compose corren solo en escritorio), así que el chequeo no aplica.
tasks.matching { it.name.startsWith("checkComposeUiTestConfiguration") }.configureEach { enabled = false }
