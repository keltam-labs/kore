import org.gradle.api.GradleException
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.api.publish.PublishingExtension
import org.gradle.api.publish.maven.MavenPublication
import org.gradle.api.publish.maven.tasks.PublishToMavenRepository
import org.gradle.kotlin.dsl.configure
import org.gradle.kotlin.dsl.withType

/**
 * Publishes `com.keltam.kore:<module>:<kore.version>` to the repository's GitHub Packages registry. Keep
 * credentials out of the repository and read both values from the same source. GitHub Actions
 * (`GITHUB_ACTIONS=true`) uses `GITHUB_ACTOR` and `GITHUB_TOKEN`. Local builds use `keltam.gpr.user` and
 * `keltam.gpr.token` in `~/.gradle/gradle.properties` so an exported token for another account cannot be paired
 * with the local username. The `keltam.` prefix avoids conflicts with other repositories' `gpr.*` properties.
 * GitHub Packages versions cannot be uploaded twice. [PublishToMavenRepository] tasks fail before upload if
 * credentials are missing, `kore.version` does not match `X.Y.Z` or iOS is disabled. These checks do not apply
 * to `build` or `publishToMavenLocal`.
 */
class PublishConventionPlugin : Plugin<Project> {
    override fun apply(target: Project) = with(target) {
        pluginManager.apply("maven-publish")

        val koreVersion = property("kore.version").toString()
        group = KORE_GROUP
        version = koreVersion

        val inCi = providers.environmentVariable("GITHUB_ACTIONS").orNull == "true"
        val (publishingUser, token) = if (inCi) {
            providers.environmentVariable("GITHUB_ACTOR").orNull to providers.environmentVariable("GITHUB_TOKEN").orNull
        } else {
            providers.gradleProperty("keltam.gpr.user").orNull to providers.gradleProperty("keltam.gpr.token").orNull
        }
        val credentialSource = if (inCi) {
            "GITHUB_ACTOR / GITHUB_TOKEN in the job environment"
        } else {
            "keltam.gpr.user / keltam.gpr.token in ~/.gradle/gradle.properties"
        }
        val hasCredentials = !publishingUser.isNullOrBlank() && !token.isNullOrBlank()
        val iosEnabled = koreIosEnabled()

        extensions.configure<PublishingExtension> {
            repositories {
                maven {
                    name = "GitHubPackages"
                    url = uri("https://maven.pkg.github.com/keltam-labs/kore")
                    // Only declare complete credentials. Gradle rejects null values before doFirst with a
                    // “Value not set” error that omits the source.
                    if (hasCredentials) {
                        credentials {
                            username = publishingUser
                            password = token
                        }
                    }
                }
            }
            publications.withType<MavenPublication>().configureEach {
                pom {
                    name.set(project.name)
                    // Read lazily because the module sets its description after applying the plugin in `plugins
                    // {}`.
                    description.set(
                        project.provider {
                            project.description ?: "Kore: MVI framework for Kotlin and Compose Multiplatform"
                        },
                    )
                    url.set("https://github.com/keltam-labs/kore")
                    licenses {
                        license {
                            name.set("Kore commercial license")
                            url.set("https://docs.keltam.com/kore/licencia/")
                        }
                    }
                }
            }
        }

        // Capture values only. The configuration cache stores the action and cannot retain the project.
        tasks.withType<PublishToMavenRepository>().configureEach {
            doFirst {
                val problems = buildList {
                    if (!hasCredentials) {
                        add("Missing credentials: $credentialSource")
                    }
                    if (!PUBLISHABLE_VERSION.matches(koreVersion)) {
                        add("kore.version=$koreVersion cannot be published. Use X.Y.Z from the release tag")
                    }
                    if (!iosEnabled) {
                        add("Publishing requires iOS (kore.ios=false). Publish on macOS with kore.ios=true")
                    }
                }
                if (problems.isNotEmpty()) {
                    throw GradleException(
                        "Cannot upload to GitHub Packages:\n" + problems.joinToString("\n") { "- $it" },
                    )
                }
            }
        }
    }
}

/**
 * Maven group for all artifacts. Keep [koreNamespace], the local Maven path in the POM check in
 * `.github/workflows/ci.yml` and the README in sync.
 */
internal const val KORE_GROUP = "com.keltam.kore"

/** Required format of the release version derived from the `vX.Y.Z` tag. */
private val PUBLISHABLE_VERSION = Regex("""\d+\.\d+\.\d+""")
