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

/** Checks declared project dependencies and writes the report to `build/reports/kore/modules.txt`. */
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
                logger.warn("Kore ($path): feature(...) requires layer(...) if the path does not identify a layer.")
            }
            return@afterEvaluate
        }

        // Share only strings because modules can load the plugin in different class loaders.
        extensions.extraProperties.set(MODULE_LAYER, layer.name)
        source.feature?.let { extensions.extraProperties.set(MODULE_FEATURE, it) }

        val mode = kore.moduleCheck
        val taskProvider = tasks.register("koreCheckModules", KoreCheckModules::class.java) { task ->
            task.group = "verification"
            task.description = "Validates dependencies between Kore layers."
            task.mode.convention(mode)
            task.violations.convention(emptyList())
            task.report.convention(report)
        }
        check = taskProvider
        tasks.named("check").configure { it.dependsOn(taskProvider) }
    }

    // Start listening in apply and read metadata after configuration. Pass only values to the task to avoid
    // resolving artifacts or retaining projects in the configuration cache.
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
                task.doNotTrackState("Kore displays warnings on every run.")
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
        // A project can depend on itself, as Android KMP host tests do.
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
                    "fixture is only allowed in test configurations.\nMove the dependency to a test source set."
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
            "design can only depend on core and design.\nMove the shared contract to core or declare its layer."
        }
    }
    val sameFeature = source.feature != null && source.feature == target.feature
    return when {
        to == KoreLayer.Design ->
            if (from in designConsumers) {
                null
            } else {
                "${from.name.lowercase()} cannot depend on design.\nUse design from ui, app or navigation."
            }
        from == KoreLayer.App -> null
        from == KoreLayer.Core || from == KoreLayer.Navigation ->
            if (to in featureLayers) {
                "${from.name.lowercase()} cannot depend on feature modules.\nMove the shared contract to core."
            } else {
                null
            }
        from == KoreLayer.Fixture ->
            if (to == KoreLayer.Domain && sameFeature) {
                null
            } else {
                "fixture can only depend on its own feature's domain.\nUse the contract from its own domain."
            }
        to == KoreLayer.Fixture -> null // Check production access on the classpaths.
        to in implementationLayers && !sameFeature ->
            "A feature cannot depend on ui or data from another feature.\nDepend on its domain instead."
        from == KoreLayer.Domain ->
            if (to == KoreLayer.Domain && !sameFeature) {
                null
            } else {
                "domain can only depend on the domain of other features.\nExtract the contract into a domain module."
            }
        from == KoreLayer.Data ->
            if (to == KoreLayer.Domain || to == KoreLayer.Core) {
                null
            } else {
                "data can only depend on domain and core.\nUse a contract in domain or a core module."
            }
        from == KoreLayer.Ui ->
            if (to == KoreLayer.Domain || to == KoreLayer.Core || to == KoreLayer.Navigation) {
                null
            } else {
                "ui can only depend on domain, core, navigation and design.\n" +
                    "Declare the contract in domain and wire it up in app."
            }
        else -> null
    }
}

private val designConsumers = setOf(KoreLayer.Ui, KoreLayer.App, KoreLayer.Navigation)
private val implementationLayers = setOf(KoreLayer.Data, KoreLayer.Ui)
private val featureLayers = implementationLayers + setOf(KoreLayer.Domain, KoreLayer.Fixture)
