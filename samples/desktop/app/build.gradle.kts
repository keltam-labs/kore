// La app de ejemplo, de escritorio (ver samples/desktop/README.md): no se publica. `./gradlew :samples:desktop:app:run`.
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
    implementation(project(":samples:desktop:notes"))
    implementation(project(":kore"))
    implementation(project(":kore-compose"))
    implementation(project(":kore-ktorfit"))
    implementation(compose.desktop.currentOs)
    implementation(libs.compose.material3)
    // El servidor de la app es de mentira: un MockEngine de Ktor que responde en memoria.
    implementation(libs.ktor.client.mock)

    ksp(project(":kore-compiler"))
    ksp(libs.ktorfit.ksp)

    testImplementation(libs.kotlin.test)
    testImplementation(libs.compose.ui.test)
}

compose.desktop {
    application {
        mainClass = "com.gucodero.kore.sample.app.MainKt"
    }
}
