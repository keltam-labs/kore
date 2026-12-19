/*
 * Los convention plugins de Kore. Es un included build: el build principal lo incluye desde sus settings
 * y comparte su catálogo de versiones.
 */
dependencyResolutionManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
    versionCatalogs {
        create("libs") {
            from(files("../gradle/libs.versions.toml"))
        }
    }
}

rootProject.name = "build-logic"
include(":convention", ":ktlint-rules", ":named-arguments")
