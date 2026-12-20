import java.util.Properties

plugins {
    `java-gradle-plugin`
    alias(libs.plugins.kotlin.jvm)
    id("kore.publish") apply false
}

// The included build has its own properties. Use the root's local value or the release's -P override.
val defaults = providers.fileContents(layout.projectDirectory.file("../gradle.properties")).asText.map { contents ->
    Properties().apply { load(contents.reader()) }
}
extra["kore.version"] = providers
    .gradleProperty("kore.version")
    .orElse(
        defaults.map { it.getProperty("kore.version") },
    ).get()
extra["kore.ios"] = providers
    .gradleProperty("kore.ios")
    .orElse(
        defaults.map { it.getProperty("kore.ios") },
    ).get()
apply(plugin = "kore.publish")

description = "Kore: Gradle plugin that configures the runtime and KSP symbol processor"

val koreVersion = project.version.toString()

kotlin {
    jvmToolchain(17)
}

// The main build invokes tasks at the root of this included build.
listOf("build", "publishToMavenLocal", "publish").forEach { lifecycle ->
    tasks.named(lifecycle) {
        dependsOn(subprojects.map { "${it.path}:$lifecycle" })
    }
}

dependencies {
    implementation("dev.mokkery:mokkery-gradle:${libs.versions.mokkery.get()}")
    implementation("com.diffplug.spotless:spotless-plugin-gradle:${libs.versions.spotless.get()}")
    compileOnly("org.jetbrains.kotlin:kotlin-gradle-plugin:${libs.versions.kotlin.get()}")
    compileOnly("com.google.devtools.ksp:symbol-processing-gradle-plugin:${libs.versions.ksp.get()}")
    compileOnly("com.android.tools.build:gradle-api:${libs.versions.agp.get()}")

    testImplementation(gradleTestKit())
    testImplementation(libs.kotlin.test.junit)
}

gradlePlugin {
    plugins {
        register("kore") {
            id = "com.keltam.kore"
            implementationClass = "com.keltam.kore.gradle.KorePlugin"
            displayName = "Kore"
            description = project.description
        }
    }
}

tasks.processResources {
    from("../.editorconfig") { rename { "kore.editorconfig" } }
    val versions = mapOf(
        "kotlinVersion" to libs.versions.kotlin.get(),
        "ktlintVersion" to libs.versions.ktlint.get(),
        "koreVersion" to koreVersion,
        "koinVersion" to libs.versions.koin.get(),
    )
    inputs.properties(versions)
    filesMatching("kore-plugin.properties") { expand(versions) }
}

// TestKit resolves the published JAR and POMs from a local file repository.
val testPluginRepository = layout.buildDirectory.dir("test-plugin-repository")
val pluginArtifact = "${project.name}-$koreVersion"
val stageTestPlugin by tasks.registering(Sync::class) {
    // Use local values because the configuration cache cannot store rename closures that capture the script.
    val version = koreVersion
    val artifactPom = "$pluginArtifact.pom"
    val marker = "com.keltam.kore.gradle.plugin"
    val markerPom = "$marker-$version.pom"
    into(testPluginRepository)
    into("com/keltam/kore/${project.name}/$version") {
        from(tasks.jar.flatMap { it.archiveFile })
        from(tasks.named("generatePomFileForPluginMavenPublication")) {
            rename { artifactPom }
        }
    }
    into("com/keltam/kore/$marker/$version") {
        from(tasks.named("generatePomFileForKorePluginMarkerMavenPublication")) {
            rename { markerPom }
        }
    }
}

tasks.test {
    dependsOn(stageTestPlugin)
    inputs.dir(testPluginRepository)
    useJUnit()
    systemProperty("koreBuild", rootDir.parentFile.absolutePath)
    systemProperty(
        "testPluginRepository",
        testPluginRepository
            .get()
            .asFile
            .toURI()
            .toASCIIString(),
    )
    systemProperty("kotlinVersion", libs.versions.kotlin.get())
    systemProperty(
        "coroutinesVersion",
        libs.versions.kotlinx.coroutines
            .get(),
    )
    systemProperty("kspVersion", libs.versions.ksp.get())
    systemProperty("agpVersion", libs.versions.agp.get())
    systemProperty("composeVersion", libs.versions.composeMultiplatform.get())
    systemProperty(
        "androidCompileSdk",
        libs.versions.android.compileSdk
            .get(),
    )
    systemProperty(
        "androidCompileSdkMinor",
        libs.versions.android.compileSdkMinor
            .get(),
    )
    systemProperty(
        "androidMinSdk",
        libs.versions.android.minSdk
            .get(),
    )
    systemProperty("koreVersion", koreVersion)
}
