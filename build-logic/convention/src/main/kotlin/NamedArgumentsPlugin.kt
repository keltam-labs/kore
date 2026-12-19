import org.gradle.api.Project
import org.gradle.api.provider.Provider
import org.jetbrains.kotlin.gradle.plugin.KotlinCompilation
import org.jetbrains.kotlin.gradle.plugin.KotlinCompilerPluginSupportPlugin
import org.jetbrains.kotlin.gradle.plugin.SubpluginArtifact
import org.jetbrains.kotlin.gradle.plugin.SubpluginOption
import org.jetbrains.kotlin.gradle.tasks.KotlinCompilationTask
import java.io.File

/** Carga el checker desde el build incluido, sin publicarlo ni añadirlo a las librerías. */
class NamedArgumentsPlugin : KotlinCompilerPluginSupportPlugin {
    override fun apply(target: Project) {
        val compilations = target.tasks.withType(KotlinCompilationTask::class.java)
        target.tasks.register("compileNamedArguments") {
            dependsOn(compilations)
        }
    }

    override fun isApplicable(kotlinCompilation: KotlinCompilation<*>): Boolean = true

    override fun getCompilerPluginId(): String = "com.keltam.kore.named-arguments"

    override fun getPluginArtifact(): SubpluginArtifact = SubpluginArtifact(
        "com.keltam.kore.buildlogic",
        "named-arguments",
        "local",
    )

    override fun applyToCompilation(kotlinCompilation: KotlinCompilation<*>): Provider<List<SubpluginOption>> {
        val project = kotlinCompilation.target.project
        val root = project.rootDir
        return project.providers
            .gradleProperty("kore.namedArgumentsFix")
            .map { path ->
                val file = File(path)
                val output = if (file.isAbsolute) file else root.resolve(file)
                require(output.extension == "tsv") { "kore.namedArgumentsFix requiere un archivo .tsv" }
                listOf(SubpluginOption("fixOutput", output.absolutePath))
            }.orElse(emptyList())
    }
}
