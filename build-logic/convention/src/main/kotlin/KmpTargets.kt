import com.android.build.api.dsl.KotlinMultiplatformAndroidLibraryExtension
import org.gradle.api.Project
import org.gradle.api.artifacts.VersionCatalog
import org.gradle.api.artifacts.VersionCatalogsExtension
import org.gradle.api.plugins.ExtensionAware
import org.gradle.kotlin.dsl.configure
import org.gradle.kotlin.dsl.getByType
import org.jetbrains.kotlin.gradle.ExperimentalWasmDsl
import org.jetbrains.kotlin.gradle.dsl.KotlinMultiplatformExtension

/** Targets compartidos por las librerías publicadas y las fixtures de KSP. */
internal fun Project.configureKmpTargets(
    androidNamespace: String,
    headless: Boolean,
) {
    val libs = extensions.getByType<VersionCatalogsExtension>().named("libs")
    val iosEnabled = koreIosEnabled()
    val hasWebTargets = extensions.extraProperties.properties["kore.webTargets"] != false

    extensions.configure<KotlinMultiplatformExtension> {
        jvmToolchain(KORE_JVM_TOOLCHAIN)
        (this as ExtensionAware).extensions.configure<KotlinMultiplatformAndroidLibraryExtension>("android") {
            namespace = androidNamespace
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
            if (headless) {
                testRuns.named("test") {
                    executionTask.configure { systemProperty("java.awt.headless", "true") }
                }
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
    }
}

/**
 * La versión [alias] del catálogo, o un error que dice cuál falta: un `findVersion(alias).get()` solo diría
 * «No value present».
 */
private fun VersionCatalog.versionOf(alias: String): String = findVersion(alias)
    .orElseThrow { IllegalStateException("Falta la versión '$alias' en gradle/libs.versions.toml") }
    .requiredVersion
