import com.android.build.api.dsl.KotlinMultiplatformAndroidLibraryExtension
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.api.artifacts.MinimalExternalModuleDependency
import org.gradle.api.artifacts.VersionCatalog
import org.gradle.api.artifacts.VersionCatalogsExtension
import org.gradle.api.plugins.ExtensionAware
import org.gradle.api.provider.Provider
import org.gradle.kotlin.dsl.configure
import org.gradle.kotlin.dsl.getByType
import org.jetbrains.kotlin.gradle.ExperimentalWasmDsl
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

        val libs = extensions.getByType<VersionCatalogsExtension>().named("libs")
        val iosEnabled = koreIosEnabled()
        val hasWebTargets = extensions.extraProperties.properties["kore.webTargets"] != false

        extensions.configure<KotlinMultiplatformExtension> {
            jvmToolchain(KORE_JVM_TOOLCHAIN)
            // Una librería: todo lo público se declara `public` a propósito.
            explicitApi()

            (this as ExtensionAware).extensions.configure<KotlinMultiplatformAndroidLibraryExtension>("android") {
                namespace = koreNamespace()
                compileSdk {
                    version = release(libs.versionOf("android-compileSdk").toInt()) {
                        minorApiLevel = libs.versionOf("android-compileSdkMinor").toInt()
                    }
                }
                minSdk = libs.versionOf("android-minSdk").toInt()
                // commonTest también corre en la JVM contra la variante Android de Kore y de lifecycle, la que usan
                // los tests de host de quien usa la librería. Sin Robolectric, android.jar solo trae stubs que lanzan
                // al llamarlos: se deja así (sin isReturnDefaultValues) para que un test que toque uno falle en vez
                // de pasar con un 0 o un null inventado.
                withHostTest {}
            }
            if (iosEnabled) {
                iosArm64()
                iosSimulatorArm64()
            }
            jvm("desktop") {
                // Sin pantalla: el EDT de Swing (el Dispatchers.Main de escritorio) funciona igual, y en macOS no
                // hay que levantar AppKit, que en un runner de CI sin sesión gráfica puede tardar o colgarse.
                testRuns.named("test") {
                    executionTask.configure { systemProperty("java.awt.headless", "true") }
                }
            }
            if (hasWebTargets) {
                js {
                    browser()
                }
                @OptIn(ExperimentalWasmDsl::class)
                wasmJs {
                    browser()
                }
            }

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
 * El namespace de Android: `com.gucodero.kore` para `:kore` y `com.gucodero.kore.compose` para `:kore-compose`.
 *
 * Repite el prefijo de [KORE_GROUP]: si cambia el grupo, cambia también aquí.
 */
internal fun Project.koreNamespace(): String =
    "com.gucodero." + name.replace('-', '.')

/**
 * La versión [alias] del catálogo, o un error que dice cuál falta: un `findVersion(alias).get()` solo diría
 * «No value present».
 */
private fun VersionCatalog.versionOf(alias: String): String =
    findVersion(alias).orElseThrow { IllegalStateException("Falta la versión '$alias' en gradle/libs.versions.toml") }
        .requiredVersion

/** La librería [alias] del catálogo, o un error que dice cuál falta. */
private fun VersionCatalog.libraryOf(alias: String): Provider<MinimalExternalModuleDependency> =
    findLibrary(alias).orElseThrow { IllegalStateException("Falta la librería '$alias' en gradle/libs.versions.toml") }
