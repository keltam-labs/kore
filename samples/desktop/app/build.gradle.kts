// La app de ejemplo, de escritorio (ver samples/desktop/README.md): no se publica. `./gradlew :samples:desktop:app:run`.
plugins {
    alias(libs.plugins.kotlin.jvm)
    id("kore.named-arguments")
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.compose.multiplatform)
    alias(libs.plugins.compose.compiler)
    id("com.keltam.kore")
}

group = "com.keltam.kore.sample.app"

kotlin {
    jvmToolchain(21)
}

kore {
    app()
    compose()
    networking()
}

dependencies {
    implementation(project(":kore-driver"))
    implementation(project(":kore-agent"))
    implementation(project(":kore-agent-ui"))
    implementation(project(":kore-speech-whisper"))
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.compose.foundation)
    implementation(compose.desktop.currentOs)
    implementation(project(":samples:desktop:navigation:routes"))
    implementation(project(":samples:desktop:feature:notes"))
    implementation(project(":samples:desktop:feature:about"))
    implementation(libs.compose.ui)
    implementation(libs.compose.material3)
    // El servidor de la app es de mentira: un MockEngine de Ktor que responde en memoria.
    implementation(libs.ktor.client.mock)

    testImplementation(libs.kotlin.test)
    testImplementation(libs.kotlinx.serialization.json)
    testImplementation(libs.compose.ui.test)
}

compose.desktop {
    application {
        mainClass = "com.keltam.kore.sample.app.MainKt"
    }
}

val specSchema = rootProject.file("doc/kore-spec.schema.json")
tasks.named<Test>("test") {
    inputs.file(specSchema)
    systemProperty("kore.spec.schema", specSchema.absolutePath)
}
