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
 * Una librería KMP de Kore: Android, iOS (salvo con `kore.ios=false`, ver [koreIosEnabled]), Desktop
 * (`jvm("desktop")`), `js` y `wasmJs`, con API explícita y publicada con [PublishConventionPlugin].
 * Cada módulo puede omitir Web fijando `extra["kore.webTargets"] = false` antes de aplicar la convención.
 */
class KmpLibraryConventionPlugin : Plugin<Project> {
    override fun apply(target: Project) = with(target) {
        pluginManager.apply("org.jetbrains.kotlin.multiplatform")
        pluginManager.apply("com.android.kotlin.multiplatform.library")
        pluginManager.apply("kore.publish")
        pluginManager.apply("kore.named-arguments")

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
 * La versión de Java de todo Kore: la que pide la librería a quien la usa.
 *
 * Si cambia, hay que cambiar también `java-version` en `.github/workflows/ci.yml` (jobs `build` y `build-macos`) y
 * en `release.yml`, el comentario de foojay en `settings.gradle.kts` y el README. Si no, nada falla: foojay baja el
 * otro JDK en cada corrida del CI, que solo se vuelve más lento.
 */
internal const val KORE_JVM_TOOLCHAIN = 17

/**
 * El namespace de Android: `com.keltam.kore` para `:kore` y `com.keltam.kore.compose` para `:kore-compose`.
 *
 * Repite el prefijo de [KORE_GROUP]: si cambia el grupo, cambia también aquí.
 */
internal fun Project.koreNamespace(): String = "com.keltam." + name.replace('-', '.')

/** La librería [alias] del catálogo, o un error que dice cuál falta. */
private fun VersionCatalog.libraryOf(alias: String): Provider<MinimalExternalModuleDependency> =
    findLibrary(alias).orElseThrow { IllegalStateException("Falta la librería '$alias' en gradle/libs.versions.toml") }
