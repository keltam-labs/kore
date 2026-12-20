pluginManagement {
    // Kore convention plugins include kore.kmp-library, kore.jvm-library and kore.publish.
    includeBuild("build-logic")
    includeBuild("kore-gradle-plugin")
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

plugins {
    // Download the toolchain JDK if it is missing locally.
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}

dependencyResolutionManagement {
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "kore"

// Also include the build here to resolve the ktlint rules and the E3 checker.
includeBuild("kore-gradle-plugin")

include(
    ":kore",
    ":kore-annotations",
    ":kore-spec",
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

// Unpublished processor test modules (see fixtures/README.md).
include(":fixtures:feature", ":fixtures:app")

// Unpublished desktop sample (see samples/desktop/README.md).
include(
    ":samples:desktop:core:network",
    ":samples:desktop:navigation:routes",
    ":samples:desktop:feature:notes",
    ":samples:desktop:feature:about",
    ":samples:desktop:app",
)

// Include each standalone tutorial project in the aggregate build.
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
