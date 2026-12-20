import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.kotlin.dsl.configure
import org.jetbrains.kotlin.gradle.dsl.KotlinMultiplatformExtension
import org.jetbrains.kotlin.gradle.tasks.KotlinCompilationTask

/** Keeps manual KSP integration in fixtures without applying the Kore plugin or publishing artifacts. */
class KmpFixtureConventionPlugin : Plugin<Project> {
    override fun apply(target: Project) = with(target) {
        configureKmpTargets(
            "com.keltam.kore.fixtures.$name",
            headless = false,
        )
        extensions.configure<KotlinMultiplatformExtension> {
            sourceSets.getByName("commonMain").kotlin.srcDir("build/generated/ksp/metadata/commonMain/kotlin")
        }

        // Both compilation and KSP tasks for each target read commonMain sources.
        val metadata = "kspCommonMainKotlinMetadata"
        tasks.configureEach {
            if (name != metadata && (this is KotlinCompilationTask<*> || name.startsWith("ksp"))) {
                dependsOn(metadata)
            }
        }
    }
}
