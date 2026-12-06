import org.gradle.api.GradleException
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.api.publish.PublishingExtension
import org.gradle.api.publish.maven.MavenPublication
import org.gradle.api.publish.maven.tasks.PublishToMavenRepository
import org.gradle.kotlin.dsl.configure
import org.gradle.kotlin.dsl.withType

/**
 * Las coordenadas y el destino de cada artefacto: `com.gucodero.kore:<módulo>:<kore.version>`, en el GitHub
 * Packages del repo.
 *
 * Las credenciales nunca van en el repo y se toman como pareja de una sola fuente: en GitHub Actions
 * (`GITHUB_ACTIONS=true`), de `GITHUB_ACTOR` y `GITHUB_TOKEN`; fuera de él, de `gucodero.gpr.user` y
 * `gucodero.gpr.token` en `~/.gradle/gradle.properties`. Así un `GITHUB_TOKEN` de otra cuenta exportado en la
 * terminal no se mezcla con el usuario local. El prefijo `gucodero.` evita chocar con las propiedades `gpr.*` de
 * otros repositorios de GitHub Packages.
 *
 * Subir a GitHub Packages no tiene vuelta atrás (una versión no se puede volver a subir), así que las tareas
 * [PublishToMavenRepository] fallan antes de subir si faltan las credenciales, si `kore.version` no es `X.Y.Z` o
 * si iOS está apagado. `build` y `publishToMavenLocal` no pasan por esas tareas y siguen sin pedir nada.
 */
class PublishConventionPlugin : Plugin<Project> {
    override fun apply(target: Project) = with(target) {
        pluginManager.apply("maven-publish")

        val koreVersion = providers.gradleProperty("kore.version").get()
        group = KORE_GROUP
        version = koreVersion

        val enCi = providers.environmentVariable("GITHUB_ACTIONS").orNull == "true"
        val (usuario, token) = if (enCi) {
            providers.environmentVariable("GITHUB_ACTOR").orNull to providers.environmentVariable("GITHUB_TOKEN").orNull
        } else {
            providers.gradleProperty("gucodero.gpr.user").orNull to providers.gradleProperty("gucodero.gpr.token").orNull
        }
        val origenCredenciales = if (enCi) {
            "GITHUB_ACTOR / GITHUB_TOKEN en el entorno del job"
        } else {
            "gucodero.gpr.user / gucodero.gpr.token en ~/.gradle/gradle.properties"
        }
        val credencialesCompletas = !usuario.isNullOrBlank() && !token.isNullOrBlank()
        val iosEnabled = koreIosEnabled()

        extensions.configure<PublishingExtension> {
            repositories {
                maven {
                    name = "GitHubPackages"
                    url = uri("https://maven.pkg.github.com/gucodero/kore")
                    // Sin la pareja completa no se declaran: con un valor nulo, Gradle rechaza la tarea antes del
                    // doFirst con un «Value not set» que no dice de dónde salen.
                    if (credencialesCompletas) {
                        credentials {
                            username = usuario
                            password = token
                        }
                    }
                }
            }
            publications.withType<MavenPublication>().configureEach {
                pom {
                    name.set(project.name)
                    // Perezoso: el plugin se aplica en `plugins {}`, antes de que el módulo asigne su `description`.
                    description.set(
                        project.provider {
                            project.description ?: "Kore: framework MVI para Kotlin y Compose Multiplatform"
                        },
                    )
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

        // Solo valores capturados, nada de `project`: la acción se guarda en la configuration cache.
        tasks.withType<PublishToMavenRepository>().configureEach {
            doFirst {
                val problemas = buildList {
                    if (!credencialesCompletas) {
                        add("Faltan las credenciales: $origenCredenciales")
                    }
                    if (!VERSION_PUBLICABLE.matches(koreVersion)) {
                        add("kore.version=$koreVersion no se publica: usa X.Y.Z (el release la toma del tag)")
                    }
                    if (!iosEnabled) {
                        add("No se publica sin iOS (kore.ios=false): corre la publicación en macOS con kore.ios=true")
                    }
                }
                if (problemas.isNotEmpty()) {
                    throw GradleException(
                        "No se sube nada a GitHub Packages:\n" + problemas.joinToString("\n") { "- $it" },
                    )
                }
            }
        }
    }
}

/**
 * El grupo Maven de todos los artefactos. Se repite en [koreNamespace] (el namespace de Android), en el paso
 * «Comprobar los POM» de `.github/workflows/ci.yml` (la ruta en `~/.m2`) y en el README: si cambia, cambia en todos.
 */
internal const val KORE_GROUP = "com.gucodero.kore"

/** La forma que exige el release a la versión que sale del tag `vX.Y.Z`. */
private val VERSION_PUBLICABLE = Regex("""\d+\.\d+\.\d+""")
