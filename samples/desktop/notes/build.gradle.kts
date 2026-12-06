// La feature de notas de la app de ejemplo (ver samples/desktop/README.md): no se publica.
plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.ksp)
    alias(libs.plugins.compose.multiplatform)
    alias(libs.plugins.compose.compiler)
}

kotlin {
    jvmToolchain(17)
}

dependencies {
    // En un proyecto que usa Kore publicado: libs.kore, libs.kore.compose, libs.kore.ktorfit y libs.kore.compiler.
    implementation(project(":kore"))
    implementation(project(":kore-compose"))
    implementation(project(":kore-ktorfit"))
    implementation(libs.compose.foundation)
    implementation(libs.compose.material3)
    implementation(libs.compose.ui.tooling.preview)

    // Un módulo JVM corre KSP sobre su única compilación: `ksp(...)`. En uno multiplataforma es
    // `kspCommonMainMetadata`, como en fixtures/ y en el README.
    ksp(project(":kore-compiler"))
    ksp(libs.ktorfit.ksp)

    testImplementation(project(":kore-test"))
    testImplementation(libs.kotlin.test)
}
