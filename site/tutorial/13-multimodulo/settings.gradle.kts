pluginManagement {
    includeBuild("../../../kore-gradle-plugin")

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
        listOf("kore", "kore-output", "kore-sync", "kore-networking", "kore-compose", "kore-navigation", "kore-compiler", "kore-test", "kore-ktorfit").forEach { artifact ->
            substitute(module("com.gucodero.kore:$artifact")).using(project(":$artifact"))
        }
    }
}
