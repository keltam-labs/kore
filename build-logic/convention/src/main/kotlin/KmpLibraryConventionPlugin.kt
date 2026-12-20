import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.api.artifacts.MinimalExternalModuleDependency
import org.gradle.api.artifacts.VersionCatalog
import org.gradle.api.artifacts.VersionCatalogsExtension
import org.gradle.api.provider.Provider
import org.gradle.kotlin.dsl.configure
import org.gradle.kotlin.dsl.getByType
import org.jetbrains.kotlin.gradle.dsl.KotlinMultiplatformExtension

/**
 * A Kore KMP library with explicit API mode, published by [PublishConventionPlugin]. Targets Android, iOS
 * (unless `kore.ios=false`, see [koreIosEnabled]), Desktop (`jvm("desktop")`), `js` and `wasmJs`. Modules can
 * skip web targets by setting `extra["kore.webTargets"] = false` before applying the convention.
 */
class KmpLibraryConventionPlugin : Plugin<Project> {
    override fun apply(target: Project) = with(target) {
        pluginManager.apply("org.jetbrains.kotlin.multiplatform")
        pluginManager.apply("com.android.kotlin.multiplatform.library")
        pluginManager.apply("kore.publish")

        val libs = extensions.getByType<VersionCatalogsExtension>().named("libs")
        configureKmpTargets(
            koreNamespace(),
            headless = true,
        )
        extensions.configure<KotlinMultiplatformExtension> {
            explicitApi()
            sourceSets.getByName("commonTest").dependencies {
                implementation(libs.libraryOf("kotlin-test"))
                implementation(libs.libraryOf("kotlinx-coroutines-test"))
            }
        }
    }
}

/**
 * Java version required by all Kore libraries. When changing it, update `java-version` in the `build` and
 * `build-macos` jobs in `.github/workflows/ci.yml` and in `release.yml`, the foojay comment in
 * `settings.gradle.kts` and the README. Otherwise foojay silently downloads another JDK on every CI run,
 * slowing down the build.
 */
internal const val KORE_JVM_TOOLCHAIN = 17

/**
 * Android namespace, e.g. `com.keltam.kore` for `:kore` and `com.keltam.kore.compose` for `:kore-compose`. Keep
 * the prefix in sync with [KORE_GROUP].
 */
internal fun Project.koreNamespace(): String = "com.keltam." + name.replace('-', '.')

/** Returns the catalog library for [alias] or reports the missing alias. */
private fun VersionCatalog.libraryOf(alias: String): Provider<MinimalExternalModuleDependency> =
    findLibrary(alias).orElseThrow { IllegalStateException("Missing library '$alias' in gradle/libs.versions.toml") }
