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

/** Internal Kore modules also apply this plugin without the runtime or KSP. */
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
                // FIR produces the report as a side effect. Neither the cache nor incremental compilation
                // recreates it.
                task.outputs.upToDateWhen { false }
                task.outputs.doNotCacheIf("E3 migration") { true }
            }
            // Write once per build after compiling all selected modules.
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
                // On Kotlin Android, KGP 2.5 rejects sourceSets. AGP provides the app sources.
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
            task.description = "Compiles the module and names positional Kotlin arguments."
            if (migrating) {
                task.dependsOn(":$APPLY")
            } else {
                task.doLast { error("[Kore] Run koreNameArguments directly using its full name.") }
            }
        }
        target.afterEvaluate {
            if (enabled(target)) {
                val version = target.getKotlinPluginVersion()
                if (!target.supportsCompilerPlugins()) {
                    if (migrating) {
                        throw GradleException(
                            "[Kore] The koreNameArguments migration requires Kotlin 2.5.x. Current version: $version.",
                        )
                    }
                    target.warnIncompatibleKotlin("E3", "namedArguments")
                }
            }
        }
    }

    // Kotlin finalizes FIR options before Gradle finishes building the task graph.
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

        // Settings can remap projectDir. The Gradle path determines which projects are descendants.
        val directory = (start.projectDir ?: start.currentDir).canonicalFile
        val invocation = generateSequence(this) { it.parent }
            .firstOrNull { it.projectDir.canonicalFile == directory } ?: return false
        return selectors.any { it == MIGRATE || invocation.absoluteProjectPath(it) == taskPath }
    }

    private fun enabled(project: Project): Boolean =
        migrating || project.extensions.findByType(KoreExtension::class.java)?.namedArguments != false

    override fun isApplicable(kotlinCompilation: KotlinCompilation<*>): Boolean =
        kotlinCompilation.target.project.run { supportsCompilerPlugins() && enabled(this) }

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
