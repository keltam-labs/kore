package com.gucodero.kore.gradle

import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.Project
import org.gradle.api.artifacts.ProjectDependency
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.ListProperty
import org.gradle.api.provider.Property
import org.gradle.api.tasks.CacheableTask
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.TaskAction

/** Comprueba las dependencias de proyecto declaradas y escribe el informe en `build/reports/kore/modules.txt`. */
@CacheableTask
abstract class KoreCheckModules : DefaultTask() {
    @get:Input
    abstract val mode: Property<KoreModuleCheck>

    @get:Input
    abstract val violations: ListProperty<String>

    @get:OutputFile
    abstract val report: RegularFileProperty

    @TaskAction
    fun validateModules() {
        val problems = violations.get()
        val message = problems.joinToString("\n\n")
        report.get().asFile.apply {
            parentFile.mkdirs()
            writeText(if (message.isEmpty()) "" else "$message\n")
        }
        if (problems.isEmpty()) return
        when (mode.get()) {
            KoreModuleCheck.Strict -> throw GradleException(message)
            KoreModuleCheck.Warn -> logger.warn(message)
            KoreModuleCheck.Off -> Unit
        }
    }
}

internal fun Project.registerModuleCheck(kore: KoreExtension) {
    val source = kore.module(path)
    if (source.layer == null) return

    val check = tasks.register("koreCheckModules", KoreCheckModules::class.java) { task ->
        task.group = "verification"
        task.description = "Valida las dependencias entre capas de Kore."
    }
    tasks.named("check").configure { it.dependsOn(check) }

    // Espera a que todos los bloques kore {} se hayan leído. La tarea recibe solo valores,
    // sin resolver artefactos ni conservar proyectos o configuraciones en el configuration cache.
    gradle.projectsEvaluated {
        val mode = kore.moduleCheck
        val problems = if (mode == KoreModuleCheck.Off) emptyList() else moduleViolations(source)
        val report = layout.buildDirectory.file("reports/kore/modules.txt")
        check.configure { task ->
            task.mode.set(mode)
            task.violations.set(problems)
            task.report.set(report)
            if (mode == KoreModuleCheck.Warn && problems.isNotEmpty()) {
                task.doNotTrackState("Las advertencias de Kore se muestran en cada ejecución.")
            }
        }
    }
}

private fun Project.moduleViolations(source: KoreModule): List<String> {
    val targets = mutableMapOf<String, KoreModule>()
    return configurations.flatMap { configuration ->
        val test = configuration.name.isTestConfiguration()
        val projectDependencies = configuration.dependencies.withType(ProjectDependency::class.java).toMutableSet()
        if (!test) {
            // También detecta las dependencias de test que llegan a producción por extendsFrom.
            configuration.hierarchy.filter { it.name.isTestConfiguration() }.forEach { parent ->
                projectDependencies.addAll(parent.dependencies.withType(ProjectDependency::class.java))
            }
        }
        projectDependencies.mapNotNull { dependency ->
            val target = targets.getOrPut(dependency.path) {
                val extension = rootProject.findProject(dependency.path)
                    ?.extensions?.findByType(KoreExtension::class.java)
                extension?.module(dependency.path) ?: KoreModule.infer(dependency.path)
            }
            val rule = violatedRule(source, target, test) ?: return@mapNotNull null
            "Kore ($path): ${configuration.name} → ${dependency.path}. $rule"
        }
    }.distinct().sorted()
}

private val configurationWords = Regex("(?<=[a-z0-9])(?=[A-Z])|[^A-Za-z0-9]+")

private fun String.isTestConfiguration(): Boolean =
    split(configurationWords).any { it.equals("test", ignoreCase = true) }

private fun violatedRule(source: KoreModule, target: KoreModule, test: Boolean): String? {
    val to = target.layer ?: return null
    val from = source.layer ?: return null
    val sameFeature = source.feature != null && source.feature == target.feature
    return when {
        to == KoreLayer.Fixture && !test ->
            "fixture solo se admite en configuraciones de test.\nMueve la dependencia a un source set de test."
        from == KoreLayer.App -> null
        from == KoreLayer.Core || from == KoreLayer.Navigation ->
            if (to in featureLayers) "${from.name.lowercase()} no puede depender de features.\nMueve el contrato compartido a core."
            else null
        from == KoreLayer.Fixture ->
            if (to == KoreLayer.Domain && sameFeature) null
            else "fixture solo puede depender del domain de su feature.\nUsa el contrato de su propio domain."
        to == KoreLayer.Fixture -> null // En los tests de las capas de feature.
        to in implementationLayers && !sameFeature ->
            "Una feature no puede depender de ui ni de data de otra feature.\nDepende de su domain."
        from == KoreLayer.Domain ->
            if (to == KoreLayer.Domain && !sameFeature) null
            else "domain solo puede depender del domain de otras features.\nExtrae el contrato a un domain."
        from == KoreLayer.Data ->
            if (to == KoreLayer.Domain || to == KoreLayer.Core) null
            else "data solo puede depender de domain y core.\nUsa un contrato en domain o un módulo de core."
        from == KoreLayer.Ui ->
            if (to == KoreLayer.Domain || to == KoreLayer.Core || to == KoreLayer.Navigation) null
            else "ui solo puede depender de domain, core y navigation.\nDeclara el contrato en domain y conéctalo en app."
        else -> null
    }
}

private val implementationLayers = setOf(KoreLayer.Data, KoreLayer.Ui)
private val featureLayers = implementationLayers + setOf(KoreLayer.Domain, KoreLayer.Fixture)
