import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.kotlin.dsl.configure
import org.jetbrains.kotlin.gradle.dsl.KotlinMultiplatformExtension
import org.jetbrains.kotlin.gradle.tasks.KotlinCompilationTask

/** Mantiene la integración manual de KSP en las fixtures sin aplicar el plugin de Kore ni publicar. */
class KmpFixtureConventionPlugin : Plugin<Project> {
    override fun apply(target: Project) = with(target) {
        pluginManager.apply("kore.named-arguments")
        configureKmpTargets(
            "com.keltam.kore.fixtures.$name",
            headless = false,
        )
        extensions.configure<KotlinMultiplatformExtension> {
            sourceSets.getByName("commonMain").kotlin.srcDir("build/generated/ksp/metadata/commonMain/kotlin")
        }

        // Tanto las compilaciones como las tareas KSP de cada target leen las fuentes de commonMain.
        val metadata = "kspCommonMainKotlinMetadata"
        tasks.configureEach {
            if (name != metadata && (this is KotlinCompilationTask<*> || name.startsWith("ksp"))) {
                dependsOn(metadata)
            }
        }
    }
}
