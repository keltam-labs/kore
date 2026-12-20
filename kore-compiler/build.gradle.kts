import org.gradle.process.CommandLineArgumentProvider

plugins {
    id("kore.jvm-library")
}

description = "Kore KSP processor"

/**
 * The processor links to kore-spec directly and refers to runtime types by fully qualified name in KoreNames.kt.
 * Tests compile against the desktop variants to catch stale names.
 */
val driverFixture by configurations.creating {
    isTransitive = false
}

// Keep the transitive kore-mcp driver off the classpath for tests without a driver.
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
    implementation(project(":kore-spec"))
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
