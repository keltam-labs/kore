pluginManagement {
    // Los convention plugins de Kore: kore.kmp-library, kore.jvm-library y kore.publish.
    includeBuild("build-logic")
    includeBuild("kore-gradle-plugin")
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

plugins {
    // Baja el JDK de las toolchains si la máquina no lo tiene.
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}

dependencyResolutionManagement {
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "kore"

// También como build incluido normal: resuelve las reglas de ktlint y el checker de E3.
includeBuild("kore-gradle-plugin")

include(
    ":kore",
    ":kore-annotations",
    ":kore-output",
    ":kore-sync",
    ":kore-compose",
    ":kore-navigation",
    ":kore-driver",
    ":kore-agent",
    ":kore-agent-ui",
    ":kore-speech",
    ":kore-speech-whisper",
    ":kore-mcp",
    ":kore-networking",
    ":kore-compiler",
    ":kore-test",
)

// Módulos de prueba del procesador; no se publican (fixtures/README.md).
include(":fixtures:feature", ":fixtures:app")

// La app de ejemplo, de escritorio; no se publica (samples/desktop/README.md).
include(
    ":samples:desktop:core:network",
    ":samples:desktop:navigation:routes",
    ":samples:desktop:feature:notes",
    ":samples:desktop:feature:about",
    ":samples:desktop:app",
)

// Cada directorio con settings propios se puede probar también como parte de este build.
if (providers
        .gradleProperty("kore.tutorial")
        .orNull == "true"
) {
    val tutorial = file("site/tutorial")
    include(":tutorial")
    project(":tutorial").projectDir = tutorial
    tutorial
        .listFiles()
        .orEmpty()
        .filter {
            it.isDirectory && it
                .resolve("settings.gradle.kts")
                .isFile
        }.sortedBy { it.name }
        .forEach { step ->
            val path = ":tutorial:${step.name}"
            include(path)
            project(path).projectDir = step
            step
                .listFiles()
                .orEmpty()
                .filter {
                    it.isDirectory && it
                        .resolve("build.gradle.kts")
                        .isFile
                }.sortedBy { it.name }
                .forEach { module ->
                    val modulePath = "$path:${module.name}"
                    include(modulePath)
                    project(modulePath).projectDir = module
                }
        }
}
