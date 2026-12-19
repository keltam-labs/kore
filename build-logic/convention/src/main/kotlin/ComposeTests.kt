import org.gradle.api.Project
import org.gradle.api.artifacts.VersionCatalogsExtension
import org.gradle.kotlin.dsl.getByType
import org.jetbrains.kotlin.gradle.dsl.KotlinMultiplatformExtension

/** Añade las pruebas de UI de escritorio con el binario de Compose de la plataforma local. */
fun Project.composeDesktopTests(currentOs: Any) {
    val libs = extensions.getByType<VersionCatalogsExtension>().named("libs")
    extensions.getByType<KotlinMultiplatformExtension>().sourceSets.getByName("desktopTest").dependencies {
        implementation(currentOs)
        implementation(libs.findLibrary("compose-ui-test").get())
    }
}

/** Solo para bibliotecas sin pruebas de UI web, que no generan ejecutables de Skiko. */
fun Project.disableWebComposeTestChecks() {
    tasks.matching { it.name.startsWith("checkComposeUiTestConfiguration") }.configureEach { enabled = false }
}
