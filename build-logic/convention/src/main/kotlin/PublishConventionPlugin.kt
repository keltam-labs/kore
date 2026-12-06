import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.api.publish.PublishingExtension
import org.gradle.api.publish.maven.MavenPublication
import org.gradle.kotlin.dsl.configure
import org.gradle.kotlin.dsl.withType

/**
 * Las coordenadas y el destino de cada artefacto: `com.gucodero.kore:<módulo>:<kore.version>`, en el GitHub
 * Packages del repo.
 *
 * Las credenciales nunca van en el repo. En el CI salen de `GITHUB_ACTOR` y `GITHUB_TOKEN`; en local, de
 * `gucodero.gpr.user` y `gucodero.gpr.token` en `~/.gradle/gradle.properties`. El prefijo `gucodero.` evita chocar
 * con las propiedades `gpr.*` de otros repositorios de GitHub Packages.
 */
class PublishConventionPlugin : Plugin<Project> {
    override fun apply(target: Project) = with(target) {
        pluginManager.apply("maven-publish")

        group = KORE_GROUP
        version = providers.gradleProperty("kore.version").get()

        extensions.configure<PublishingExtension> {
            repositories {
                maven {
                    name = "GitHubPackages"
                    url = uri("https://maven.pkg.github.com/gucodero/kore")
                    credentials {
                        username = providers.environmentVariable("GITHUB_ACTOR")
                            .orElse(providers.gradleProperty("gucodero.gpr.user"))
                            .orNull
                        password = providers.environmentVariable("GITHUB_TOKEN")
                            .orElse(providers.gradleProperty("gucodero.gpr.token"))
                            .orNull
                    }
                }
            }
            publications.withType<MavenPublication>().configureEach {
                pom {
                    name.set(project.name)
                    description.set(project.description ?: "Kore: framework MVI para Kotlin y Compose Multiplatform")
                    url.set("https://github.com/gucodero/kore")
                    licenses {
                        license {
                            name.set("MIT License")
                            url.set("https://github.com/gucodero/kore/blob/main/LICENSE")
                        }
                    }
                }
            }
        }
    }
}

internal const val KORE_GROUP = "com.gucodero.kore"
