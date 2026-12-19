import org.gradle.process.CommandLineArgumentProvider

plugins {
    id("kore.jvm-library")
}

description = "Kore: el procesador KSP"

/**
 * No depende de los otros artefactos de Kore: los nombra por su nombre calificado (KoreNames.kt). Los tests sí
 * compilan contra el `kore` real (su variante de escritorio), para que un nombre desfasado falle aquí.
 */
val driverFixture by configurations.creating {
    isTransitive = false
}

// El driver transitivo de kore-mcp no debe estar en el classpath de las pruebas sin driver.
val mcpFixture by configurations.creating {
    isTransitive = false
}

dependencies {
    mcpFixture(
        project(
            path = ":kore-mcp",
            configuration = "desktopRuntimeElements",
        ),
    )
    driverFixture(
        project(
            path = ":kore-driver",
            configuration = "desktopRuntimeElements",
        ),
    )
    implementation(libs.ksp.symbol.processing.api)
    implementation(libs.kotlinpoet)
    implementation(libs.kotlinpoet.ksp)
    implementation(libs.kotlinx.serialization.json)

    testImplementation(libs.kotlin.test.junit)
    testImplementation(libs.kctfork.ksp)
    testImplementation(libs.kotlin.serialization.compiler)
    testImplementation(libs.kotlin.compose.compiler)
    testImplementation(project(":kore-navigation"))
    testImplementation(project(":kore"))
    testImplementation(project(":kore-sync"))
    testImplementation(project(":kore-networking"))
    testImplementation(project(":kore-test"))
    testImplementation(libs.ktor.client.mock)
}

val specSchema = rootProject.file("doc/kore-spec.schema.json")
tasks.named<Test>("test") {
    inputs.file(specSchema)
    val fixtureFiles = files(driverFixture)
    val mcpFiles = files(mcpFixture)
    inputs.files(fixtureFiles, mcpFiles)
    jvmArgumentProviders.add(
        CommandLineArgumentProvider {
            listOf(
                "-Dkore.driver.fixture=${fixtureFiles.singleFile.absolutePath}",
                "-Dkore.mcp.fixture=${mcpFiles.singleFile.absolutePath}",
            )
        },
    )
    systemProperty("kore.spec.schema", specSchema.absolutePath)
}
