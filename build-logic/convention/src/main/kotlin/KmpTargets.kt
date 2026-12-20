import com.android.build.api.dsl.KotlinMultiplatformAndroidLibraryExtension
import org.gradle.api.Project
import org.gradle.api.artifacts.VersionCatalog
import org.gradle.api.artifacts.VersionCatalogsExtension
import org.gradle.api.plugins.ExtensionAware
import org.gradle.kotlin.dsl.configure
import org.gradle.kotlin.dsl.getByType
import org.jetbrains.kotlin.gradle.ExperimentalWasmDsl
import org.jetbrains.kotlin.gradle.dsl.KotlinMultiplatformExtension

/** Targets shared by published libraries and KSP fixtures. */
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
            // commonTest also runs on the JVM against the Android variants of Kore and lifecycle used by
            // consumers' host tests. Without Robolectric, android.jar only provides stubs that throw when
            // called. Leave isReturnDefaultValues off so tests that call them fail instead of passing with a
            // synthetic zero or null.
            withHostTest {}
        }
        if (iosEnabled) {
            iosArm64()
            iosSimulatorArm64()
        }
        jvm("desktop") {
            // Swing's EDT (Dispatchers.Main on desktop) works in headless mode. On macOS this avoids starting
            // AppKit, which can be slow or hang on CI runners without a graphical session.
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
 * Returns the catalog version for [alias] or reports the missing alias. Calling `findVersion(alias).get()`
 * would only report “No value present”.
 */
private fun VersionCatalog.versionOf(alias: String): String = findVersion(alias)
    .orElseThrow { IllegalStateException("Missing version '$alias' in gradle/libs.versions.toml") }
    .requiredVersion
