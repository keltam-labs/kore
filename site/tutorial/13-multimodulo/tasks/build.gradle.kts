plugins {
    id("org.jetbrains.kotlin.jvm")
    id("org.jetbrains.kotlin.plugin.serialization")
    id("com.google.devtools.ksp")
    id("org.jetbrains.compose")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.keltam.kore")
}

kotlin {
    jvmToolchain(17)
    sourceSets.named("test") { kotlin.srcDir("../../recorder/src/main/kotlin") }
}

kore {
    compose()
    testing()
    networking()
}

dependencies {
    implementation("com.keltam.kore:kore-navigation")
    implementation(libs.kotlinx.serialization.json)
    implementation(project("${project.path.substringBeforeLast(':')}:network"))
    implementation(libs.compose.foundation)
    implementation(libs.compose.material3)
    testImplementation(libs.kotlin.test.junit)
    testImplementation(libs.ktor.client.mock)
    testImplementation(libs.ktor.serialization.kotlinx.json)
}

tasks.test {
    maxParallelForks = 1
    // Solo el build agregado escribe grabaciones canónicas.
    if (providers.gradleProperty("kore.tutorial").orNull == "true") {
        val recording = layout.buildDirectory.file("recordings/13-multimodulo.json")
        outputs.file(recording)
        workingDir(projectDir)
        systemProperty(
            "tutorial.recording",
            recording
                .get()
                .asFile
                .relativeTo(projectDir)
                .invariantSeparatorsPath,
        )
    }
}
