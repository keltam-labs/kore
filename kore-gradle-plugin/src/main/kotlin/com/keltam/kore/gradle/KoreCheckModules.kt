package com.keltam.kore.gradle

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
import org.gradle.api.tasks.TaskProvider
import org.jetbrains.kotlin.gradle.dsl.KotlinJvmProjectExtension
import org.jetbrains.kotlin.gradle.dsl.KotlinMultiplatformExtension
import org.jetbrains.kotlin.gradle.plugin.KotlinCompilation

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
        if (problems.isEmpty()) {
            return
        }
        when (mode.get()) {
            KoreModuleCheck.Strict -> throw GradleException(message)
            KoreModuleCheck.Warn -> logger.warn(message)
            KoreModuleCheck.Off -> Unit
        }
    }
}

internal const val MODULE_LAYER = "com.keltam.kore.module.layer"
private const val MODULE_FEATURE = "com.keltam.kore.module.feature"

internal fun Project.configureModuleCheck(
    kore: KoreExtension,
    androidClasspaths: Set<String>,
) {
    var check: TaskProvider<KoreCheckModules>? = null
    var source = KoreModule(null, null)
    val report = layout.buildDirectory.file("reports/kore/modules.txt")
    afterEvaluate {
        source = kore.module(path)
        val layer = source.layer
        if (layer == null) {
            if (kore.hasDeclaredFeature) {
                logger.warn("Kore ($path): feature(...) requiere layer(...) si la ruta no identifica una capa.")
            }
            return@afterEvaluate
        }

        // Comparte solo strings, aunque cada módulo cargue el plugin en un classloader distinto.
        extensions.extraProperties.set(MODULE_LAYER, layer.name)
        source.feature?.let { extensions.extraProperties.set(MODULE_FEATURE, it) }

        val mode = kore.moduleCheck
        val taskProvider = tasks.register("koreCheckModules", KoreCheckModules::class.java) { task ->
            task.group = "verification"
            task.description = "Valida las dependencias entre capas de Kore."
            task.mode.convention(mode)
            task.violations.convention(emptyList())
            task.report.convention(report)
        }
        check = taskProvider
        tasks.named("check").configure { it.dependsOn(taskProvider) }
    }

    // Escucha desde apply y lee los metadatos al terminar la configuración.
    // La tarea recibe solo valores, sin resolver artefactos ni conservar proyectos en la caché.
    gradle.projectsEvaluated {
        val taskProvider = check ?: return@projectsEvaluated
        val mode = kore.moduleCheck
        if (mode == KoreModuleCheck.Off) {
            return@projectsEvaluated
        }
        val problems = moduleViolations(source, androidClasspaths + kotlinMainClasspaths())
        taskProvider.configure { task ->
            task.violations.set(problems)
            if (mode == KoreModuleCheck.Warn && problems.isNotEmpty()) {
                task.doNotTrackState("Las advertencias de Kore se muestran en cada ejecución.")
            }
        }
    }
}

private fun Project.kotlinMainClasspaths(): List<String> {
    val targets = when {
        pluginManager.hasPlugin("org.jetbrains.kotlin.multiplatform") ->
            extensions.getByType(KotlinMultiplatformExtension::class.java).targets.toList()
        pluginManager.hasPlugin("org.jetbrains.kotlin.jvm") ->
            listOf(extensions.getByType(KotlinJvmProjectExtension::class.java).target)
        else -> emptyList()
    }
    return targets
        .mapNotNull { it.compilations.findByName(KotlinCompilation.MAIN_COMPILATION_NAME) }
        .flatMap { listOfNotNull(it.compileDependencyConfigurationName, it.runtimeDependencyConfigurationName) }
}

private fun Project.moduleViolations(
    source: KoreModule,
    productionClasspaths: Set<String>,
): List<String> {
    val declaredDesign = declaredDesignPaths()
    val targets = mutableMapOf<String, KoreModule>()

    fun target(path: String): KoreModule = targets.getOrPut(path) {
        val metadata = rootProject.findProject(path)?.extensions?.extraProperties
        if (metadata != null && metadata.has(MODULE_LAYER)) {
            val layer = KoreLayer.valueOf(metadata.get(MODULE_LAYER) as String)
            val feature = if (metadata.has(MODULE_FEATURE)) metadata.get(MODULE_FEATURE) as String else null
            KoreModule(layer, feature)
        } else {
            if (path in declaredDesign) KoreModule(KoreLayer.Design, null) else KoreModule.infer(path)
        }
    }

    val layerViolations = configurations.flatMap { configuration ->
        // Un proyecto puede depender de sí mismo: los tests de host del plugin KMP de Android lo hacen.
        configuration.dependencies.withType(ProjectDependency::class.java).filter { it.path != path }.mapNotNull {
            dependency ->
            val rule = violatedRule(source, target(dependency.path)) ?: return@mapNotNull null
            "Kore ($path): ${configuration.name} → ${dependency.path}. $rule"
        }
    }
    val fixtureViolations = productionClasspaths.mapNotNull(configurations::findByName).flatMap { classpath ->
        classpath.allDependencies
            .withType(ProjectDependency::class.java)
            .filter { it.path != path && target(it.path).layer == KoreLayer.Fixture }
            .map { dependency ->
                "Kore ($path): ${classpath.name} → ${dependency.path}. " +
                    "fixture solo se admite en configuraciones de test.\nMueve la dependencia a un source set de test."
            }
    }
    return (layerViolations + fixtureViolations).distinct().sorted()
}

private fun violatedRule(
    source: KoreModule,
    target: KoreModule,
): String? {
    val from = source.layer ?: return null
    val to = target.layer ?: return null
    if (from == KoreLayer.Design) {
        return if (to == KoreLayer.Core || to == KoreLayer.Design) {
            null
        } else {
            "design solo puede depender de core y design.\nMueve el contrato compartido a core o declara su capa."
        }
    }
    val sameFeature = source.feature != null && source.feature == target.feature
    return when {
        to == KoreLayer.Design ->
            if (from in designConsumers) {
                null
            } else {
                "${from.name.lowercase()} no puede depender de design.\nUsa design desde ui, app o navigation."
            }
        from == KoreLayer.App -> null
        from == KoreLayer.Core || from == KoreLayer.Navigation ->
            if (to in
                featureLayers
            ) {
                "${from.name.lowercase()} no puede depender de features.\nMueve el contrato compartido a core."
            } else {
                null
            }
        from == KoreLayer.Fixture ->
            if (to == KoreLayer.Domain && sameFeature) {
                null
            } else {
                "fixture solo puede depender del domain de su feature.\nUsa el contrato de su propio domain."
            }
        to == KoreLayer.Fixture -> null // El acceso desde producción se valida en los classpaths.
        to in implementationLayers && !sameFeature ->
            "Una feature no puede depender de ui ni de data de otra feature.\nDepende de su domain."
        from == KoreLayer.Domain ->
            if (to == KoreLayer.Domain && !sameFeature) {
                null
            } else {
                "domain solo puede depender del domain de otras features.\nExtrae el contrato a un domain."
            }
        from == KoreLayer.Data ->
            if (to == KoreLayer.Domain || to == KoreLayer.Core) {
                null
            } else {
                "data solo puede depender de domain y core.\nUsa un contrato en domain o un módulo de core."
            }
        from == KoreLayer.Ui ->
            if (to == KoreLayer.Domain || to == KoreLayer.Core || to == KoreLayer.Navigation) {
                null
            } else {
                "ui solo puede depender de domain, core, navigation y design.\nDeclara el contrato en domain y conéctalo en app."
            }
        else -> null
    }
}

private val designConsumers = setOf(KoreLayer.Ui, KoreLayer.App, KoreLayer.Navigation)
private val implementationLayers = setOf(KoreLayer.Data, KoreLayer.Ui)
private val featureLayers = implementationLayers + setOf(KoreLayer.Domain, KoreLayer.Fixture)
