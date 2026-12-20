plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
    alias(libs.plugins.compose.multiplatform)
    alias(libs.plugins.compose.compiler)
    id("com.keltam.kore")
}

kotlin {
    jvmToolchain(17)
    sourceSets.named("test") { kotlin.srcDir("../../recorder/src/main/kotlin") }
}

kore {
    app()
    packageName.set("tutorial")
    compose()
    testing()
    networking()
}

dependencies {
    implementation("com.keltam.kore:kore-navigation")
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.compose.ui)
    implementation(libs.compose.foundation)
    implementation(libs.compose.material3)
    implementation(libs.kotlinx.coroutines.swing)
    testImplementation(libs.kotlin.test.junit)
    implementation("io.ktor:ktor-client-cio:${libs.versions.ktor.get()}")
    testImplementation(libs.ktor.client.mock)
    implementation(libs.ktor.client.content.negotiation)
    implementation(libs.ktor.serialization.kotlinx.json)
}

compose.desktop {
    application {
        mainClass = "tutorial.MainKt"
    }
}

tasks.test {
    maxParallelForks = 1
    // Only the aggregate build writes canonical recordings.
    if (providers.gradleProperty("kore.tutorial").orNull == "true") {
        val recording = layout.buildDirectory.file("recordings/12-networking.json")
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
