// Un módulo de prueba del procesador (ver fixtures/README.md): no se publica.
plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.android.kotlin.multiplatform.library)
    alias(libs.plugins.ksp)
    alias(libs.plugins.kotlin.serialization)
    id("kore.kmp-fixture")
}

kotlin {
    explicitApi()

    sourceSets {
        commonMain.dependencies {
            implementation(project(":kore"))
            implementation(project(":kore-sync"))
            implementation(project(":kore-networking"))
        }
    }
}

dependencies {
    // El procesador corre una sola vez, sobre commonMain. En un proyecto que usa Kore publicado:
    // add("kspCommonMainMetadata", libs.kore.compiler)
    add("kspCommonMainMetadata", project(":kore-compiler"))
}
