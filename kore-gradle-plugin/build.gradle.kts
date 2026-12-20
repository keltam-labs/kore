import java.util.Properties

plugins {
    `java-gradle-plugin`
    alias(libs.plugins.kotlin.jvm)
    id("kore.publish") apply false
}

// El build incluido tiene sus propias propiedades. Comparte el valor local de la raíz y el -P del release.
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

description = "Kore: el plugin de Gradle que configura el runtime y el procesador KSP"

val koreVersion = project.version.toString()

kotlin {
    jvmToolchain(17)
}

// Las tareas que invoca el build principal apuntan a la raíz de este build incluido.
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

// TestKit resuelve el JAR y los POM de la publicación en un repositorio de archivos.
val testPluginRepository = layout.buildDirectory.dir("test-plugin-repository")
val pluginArtifact = "${project.name}-$koreVersion"
val stageTestPlugin by tasks.registering(Sync::class) {
    // Valores locales: el configuration cache no admite que los closures de rename capturen el script.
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
