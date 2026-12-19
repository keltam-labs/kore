package com.keltam.kore.gradle

import org.gradle.api.GradleException
import org.gradle.api.Project
import org.gradle.api.provider.Provider
import org.gradle.api.tasks.Delete
import org.jetbrains.kotlin.gradle.dsl.KotlinJvmProjectExtension
import org.jetbrains.kotlin.gradle.dsl.KotlinMultiplatformExtension
import org.jetbrains.kotlin.gradle.plugin.KotlinCompilation
import org.jetbrains.kotlin.gradle.plugin.KotlinCompilerPluginSupportPlugin
import org.jetbrains.kotlin.gradle.plugin.SubpluginArtifact
import org.jetbrains.kotlin.gradle.plugin.SubpluginOption
import org.jetbrains.kotlin.gradle.plugin.getKotlinPluginVersion
import org.jetbrains.kotlin.gradle.tasks.KotlinCompilationTask

internal fun Project.usesBuiltInKotlin(): Boolean = !pluginManager.hasPlugin("org.jetbrains.kotlin.android") &&
    providers.gradleProperty("android.builtInKotlin").orNull != "false"

private const val REPORT = "kore/named-arguments.tsv"
private const val APPLY = "applyKoreNameArguments"
private const val MIGRATE = "koreNameArguments"

/** También se aplica sin el runtime ni KSP a los módulos internos de Kore. */
class NamedArgumentsPlugin : KotlinCompilerPluginSupportPlugin {
    private var migrating = false

    override fun apply(target: Project) {
        migrating = target.isMigrationRequested()
        val compilations = target.tasks.withType(KotlinCompilationTask::class.java)
        val report = target.layout.buildDirectory.file(REPORT)
        if (migrating) {
            val reset = target.tasks.register("resetKoreNameArguments", Delete::class.java) { it.delete(report) }
            compilations.configureEach { task ->
                task.dependsOn(reset)
                // El informe es un efecto de FIR. Ni la caché ni una compilación incremental lo reconstruyen.
                task.outputs.upToDateWhen { false }
                task.outputs.doNotCacheIf("Migración de E3") { true }
            }
            // Una sola escritura por build, después de compilar todos los módulos seleccionados.
            val root = target.rootProject
            val apply = if (APPLY in root.tasks.names) {
                root.tasks.named(APPLY, KoreNameArguments::class.java)
            } else {
                root.tasks.register(APPLY, KoreNameArguments::class.java) { task ->
                    root.allprojects.forEach { project ->
                        task.buildDirectories.from(
                            project.layout.projectDirectory.dir("build"),
                            project.layout.buildDirectory,
                        )
                    }
                }
            }
            val sources = target.objects.fileCollection()
            target.afterEvaluate {
                // En Kotlin Android, KGP 2.5 rechaza sourceSets. Las fuentes de la app las aporta AGP.
                val kotlin = target.extensions.findByType(KotlinJvmProjectExtension::class.java)
                    ?: target.extensions.findByType(KotlinMultiplatformExtension::class.java)
                if (kotlin != null) {
                    sources.from(kotlin.sourceSets.map { it.kotlin })
                }
            }
            target.pluginManager.withPlugin(KorePlugin.ANDROID_APP) {
                target.addAndroidMigrationSources(sources)
            }
            val module = MigrationModule(target.projectDir, report, sources)
            apply.configure { task ->
                task.dependsOn(compilations)
                task.modules.add(module)
            }
        }
        target.tasks.register(MIGRATE) { task ->
            task.group = "Kore"
            task.description = "Compila el módulo y nombra los argumentos posicionales de Kotlin."
            if (migrating) {
                task.dependsOn(":$APPLY")
            } else {
                task.doLast { error("[Kore] Ejecuta koreNameArguments directamente con su nombre completo.") }
            }
        }
        target.afterEvaluate {
            if (enabled(target)) {
                val version = target.getKotlinPluginVersion()
                if (!target.supportsE3()) {
                    if (migrating) {
                        throw GradleException(
                            "[Kore] La migración koreNameArguments requiere Kotlin 2.5.x. Versión actual: $version.",
                        )
                    }
                    val android = target.pluginManager.hasPlugin(KorePlugin.ANDROID_APP) && target.usesBuiltInKotlin()
                    val hint = if (android) {
                        val kotlin = KorePlugin.versions.getProperty("kotlinVersion")
                        "Con Kotlin integrado de AGP, agrega al bloque plugins de la raíz " +
                            "id(\"org.jetbrains.kotlin.jvm\") version \"$kotlin\" apply false. "
                    } else {
                        ""
                    }
                    val extra = target.gradle.extensions.extraProperties
                    synchronized(extra) {
                        val key = "com.keltam.kore.e3VersionWarning"
                        if (!extra.has(key)) {
                            extra.set(key, true)
                            target.logger.warn(
                                "[Kore] E3 desactivado: requiere Kotlin 2.5.x, el proyecto usa $version. " +
                                    hint + "Para silenciar el aviso usa kore { namedArguments = false }.",
                            )
                        }
                    }
                }
            }
        }
    }

    // Kotlin fija las opciones de FIR antes de que Gradle termine de construir el grafo de tareas.
    private fun Project.isMigrationRequested(): Boolean {
        val start = gradle.startParameter
        val selectors = start.taskNames.filter { it.substringAfterLast(':') == MIGRATE }
        if (selectors.isEmpty()) {
            return false
        }
        val taskPath = absoluteProjectPath(MIGRATE)
        if (taskPath in selectors) {
            return true
        }

        // projectDir puede estar reasignado en settings. La descendencia la determina la ruta de Gradle.
        val directory = (start.projectDir ?: start.currentDir).canonicalFile
        val invocation = generateSequence(this) { it.parent }
            .firstOrNull { it.projectDir.canonicalFile == directory } ?: return false
        return selectors.any { it == MIGRATE || invocation.absoluteProjectPath(it) == taskPath }
    }

    private fun enabled(project: Project): Boolean =
        migrating || project.extensions.findByType(KoreExtension::class.java)?.namedArguments != false

    private fun Project.supportsE3(): Boolean = getKotlinPluginVersion().startsWith("2.5.")

    override fun isApplicable(kotlinCompilation: KotlinCompilation<*>): Boolean =
        kotlinCompilation.target.project.run { supportsE3() && enabled(this) }

    override fun getCompilerPluginId(): String = "com.keltam.kore.named-arguments"

    override fun getPluginArtifact(): SubpluginArtifact =
        SubpluginArtifact("com.keltam.kore", "kore-named-arguments", KorePlugin.versions.getProperty("koreVersion"))

    override fun applyToCompilation(kotlinCompilation: KotlinCompilation<*>): Provider<List<SubpluginOption>> {
        val project = kotlinCompilation.target.project
        val fix = migrating
        val defaultBuild = project.layout.projectDirectory
            .dir("build")
            .asFile
        return project.layout.buildDirectory.map { directory ->
            buildList {
                if (directory.asFile != defaultBuild) {
                    add(SubpluginOption("buildDirectory", directory.asFile.absolutePath))
                }
                if (fix) {
                    add(SubpluginOption("fixOutput", directory.file(REPORT).asFile.absolutePath))
                }
            }
        }
    }
}
