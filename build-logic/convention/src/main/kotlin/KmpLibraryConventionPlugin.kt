import com.android.build.api.dsl.KotlinMultiplatformAndroidLibraryExtension
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.api.artifacts.VersionCatalogsExtension
import org.gradle.api.plugins.ExtensionAware
import org.gradle.kotlin.dsl.configure
import org.gradle.kotlin.dsl.getByType
import org.jetbrains.kotlin.gradle.ExperimentalWasmDsl
import org.jetbrains.kotlin.gradle.dsl.KotlinMultiplatformExtension

/**
 * Una librería KMP de Kore: Android, iOS (salvo con `kore.ios=false`, ver [koreIosEnabled]), Desktop
 * (`jvm("desktop")`), `js` y `wasmJs`, con API explícita y publicada con [PublishConventionPlugin].
 */
class KmpLibraryConventionPlugin : Plugin<Project> {
    override fun apply(target: Project) = with(target) {
        pluginManager.apply("org.jetbrains.kotlin.multiplatform")
        pluginManager.apply("com.android.kotlin.multiplatform.library")
        pluginManager.apply("kore.publish")

        val libs = extensions.getByType<VersionCatalogsExtension>().named("libs")
        fun version(alias: String) = libs.findVersion(alias).get().requiredVersion
        val iosEnabled = koreIosEnabled()

        extensions.configure<KotlinMultiplatformExtension> {
            jvmToolchain(KORE_JVM_TOOLCHAIN)
            // Una librería: todo lo público se declara `public` a propósito.
            explicitApi()

            (this as ExtensionAware).extensions.configure<KotlinMultiplatformAndroidLibraryExtension>("android") {
                namespace = koreNamespace()
                compileSdk = version("android-compileSdk").toInt()
                minSdk = version("android-minSdk").toInt()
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
            jvm("desktop")
            js {
                browser()
            }
            @OptIn(ExperimentalWasmDsl::class)
            wasmJs {
                browser()
            }

            compilerOptions {
                freeCompilerArgs.add("-Xexpect-actual-classes")
            }

            sourceSets.getByName("commonTest").dependencies {
                implementation(libs.findLibrary("kotlin-test").get())
                implementation(libs.findLibrary("kotlinx-coroutines-test").get())
            }
        }
    }
}

/** La versión de Java de todo Kore: la que pide la librería a quien la usa. */
internal const val KORE_JVM_TOOLCHAIN = 17

/** El namespace de Android: `com.gucodero.kore` para `:kore` y `com.gucodero.kore.compose` para `:kore-compose`. */
internal fun Project.koreNamespace(): String =
    "com.gucodero." + name.replace('-', '.')
