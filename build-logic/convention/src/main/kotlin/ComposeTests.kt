import org.gradle.api.Project
import org.gradle.api.artifacts.VersionCatalogsExtension
import org.gradle.kotlin.dsl.getByType
import org.jetbrains.kotlin.gradle.dsl.KotlinMultiplatformExtension

/** Adds desktop UI tests using the Compose binary for the local platform. */
fun Project.composeDesktopTests(currentOs: Any) {
    val libs = extensions.getByType<VersionCatalogsExtension>().named("libs")
    extensions.getByType<KotlinMultiplatformExtension>().sourceSets.getByName("desktopTest").dependencies {
        implementation(currentOs)
        implementation(libs.findLibrary("compose-ui-test").get())
    }
}

/** Only for libraries without web UI tests that generate no Skiko executables. */
fun Project.disableWebComposeTestChecks() {
    tasks.matching { it.name.startsWith("checkComposeUiTestConfiguration") }.configureEach { enabled = false }
}
