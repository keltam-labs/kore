pluginManagement {
    includeBuild("../../../kore-gradle-plugin")

    // Mantén estas versiones alineadas con gradle/libs.versions.toml.
    plugins {
        id("org.jetbrains.kotlin.jvm") version "2.5.0"
        id("org.jetbrains.compose") version "1.13.0"
        id("org.jetbrains.kotlin.plugin.compose") version "2.5.0"
        id("com.google.devtools.ksp") version "2.3.15"
    }

    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

plugins {
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}

dependencyResolutionManagement {
    repositories {
        google()
        mavenCentral()
    }
    versionCatalogs {
        create("libs") { from(files("../../../gradle/libs.versions.toml")) }
    }
}

rootProject.name = "13-multimodulo"
include(":app", ":tasks", ":network")

includeBuild("../../..") {
    dependencySubstitution {
        listOf("kore", "kore-compose", "kore-compiler", "kore-test", "kore-ktorfit").forEach { artifact ->
            substitute(module("com.gucodero.kore:$artifact")).using(project(":$artifact"))
        }
    }
}
