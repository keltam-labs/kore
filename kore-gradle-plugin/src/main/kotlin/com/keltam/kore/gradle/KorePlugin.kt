package com.keltam.kore.gradle

import com.google.devtools.ksp.gradle.KspAATask
import com.google.devtools.ksp.gradle.KspExtension
import org.gradle.api.GradleException
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.api.plugins.UnknownPluginException
import org.gradle.api.tasks.TaskProvider
import org.gradle.util.GradleVersion
import org.jetbrains.kotlin.gradle.dsl.JvmDefaultMode
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.dsl.KotlinJvmCompilerOptions
import org.jetbrains.kotlin.gradle.dsl.KotlinJvmProjectExtension
import org.jetbrains.kotlin.gradle.dsl.KotlinMultiplatformExtension
import org.jetbrains.kotlin.gradle.plugin.KotlinCompilation
import org.jetbrains.kotlin.gradle.plugin.KotlinPlatformType
import org.jetbrains.kotlin.gradle.tasks.KotlinCompilationTask
import java.util.Properties

/**
 * Configures Kore and validates dependencies between layers. Requires Gradle 9.6.0 or later, the minimum for
 * AGP 9.5 in the catalog.
 */
class KorePlugin : Plugin<Project> {
    override fun apply(project: Project) {
        val currentGradle = GradleVersion.current()
        if (currentGradle < GradleVersion.version(MINIMUM_GRADLE)) {
            throw GradleException(
                "Kore (${project.path}) requires Gradle $MINIMUM_GRADLE or later. " +
                    "Current version: ${currentGradle.version}. Update the Gradle Wrapper.",
            )
        }
        val kore = project.extensions.create("kore", KoreExtension::class.java)
        val plugins = project.pluginManager
        listOf(KOTLIN_JVM, KOTLIN_MULTIPLATFORM, ANDROID_APP).forEach { id ->
            plugins.withPlugin(id) {
                plugins.apply(NamedArgumentsPlugin::class.java)
                project.configureMocks(kore)
                project.configureKoreFormatting(kore, versions)
            }
        }
        val androidClasspaths = mutableSetOf<String>()
        AndroidModuleClasspaths.register(project, androidClasspaths)

        if (!plugins.hasPlugin(KSP)) {
            try {
                plugins.apply(KSP)
            } catch (_: UnknownPluginException) {
                // Another plugin may still apply it before configuration ends.
            }
        }

        var androidStart: TaskProvider<GenerateKoreStart>? = null
        plugins.withPlugin(ANDROID_APP) {
            val start = project.registerStart()
            AndroidKoreStart.addGeneratedSources(project, start, kore, versions.getProperty("koreVersion"))
            androidStart = start
        }

        var compilation: Configurations? = null
        plugins.withPlugin(KSP) {
            plugins.withPlugin(KOTLIN_JVM) {
                compilation = Configurations("implementation", "ksp", "testImplementation")
                    .also { project.addKoreDependency(it.processor, "kore-compiler") }
            }
            plugins.withPlugin(KOTLIN_MULTIPLATFORM) {
                val sourceSets = project.extensions.getByType(KotlinMultiplatformExtension::class.java).sourceSets
                val commonMain = sourceSets.getByName("commonMain")
                commonMain.kotlin.srcDir(project.layout.buildDirectory.dir("generated/ksp/metadata/commonMain/kotlin"))
                compilation = Configurations(
                    commonMain.implementationConfigurationName,
                    "kspCommonMainMetadata",
                    sourceSets.getByName("commonTest").implementationConfigurationName,
                ).also { project.addKoreDependency(it.processor, "kore-compiler") }
                val metadataTasks = project.tasks
                    .withType(KspAATask::class.java)
                    .matching { it.name == KSP_METADATA_TASK }
                project.tasks.configureEach { task ->
                    if (task.name != KSP_METADATA_TASK &&
                        (task is KotlinCompilationTask<*> || task.name.startsWith("ksp"))
                    ) {
                        task.dependsOn(metadataTasks)
                    }
                }
            }
        }

        project.afterEvaluate { evaluated ->
            evaluated.configureOptions(kore, compilation, androidStart)
        }
        project.gradle.projectsEvaluated {
            if (plugins.hasPlugin(KOTLIN_MULTIPLATFORM)) {
                project.configureJvmBackedKsp()
            }
        }
        project.configureModuleCheck(kore, androidClasspaths)
        project.configureDesignCheck(kore) {
            project.addKoreDependency("ksp", "kore-compiler")
            project.addKoreDependency("implementation", "kore-annotations")
        }
    }

    private fun Project.configureJvmBackedKsp() {
        val targets = extensions
            .getByType(KotlinMultiplatformExtension::class.java)
            .targets
            .filter { it.platformType != KotlinPlatformType.common }
        val hasAndroidKmp = pluginManager.hasPlugin("com.android.kotlin.multiplatform.library")
        val (android, others) = targets.partition {
            it.platformType == KotlinPlatformType.androidJvm || (hasAndroidKmp && it.isMultiplatformAndroidTarget())
        }
        if (android.isEmpty() || others.isEmpty() || others.any { it.platformType != KotlinPlatformType.jvm }) {
            return
        }

        // K2 needs the generated declarations in the commonMain fragment.
        val jvm = others.first().compilations.getByName(KotlinCompilation.MAIN_COMPILATION_NAME)
        val classpath = jvm.compileDependencyFiles

        // Reading options from the compilation task would introduce a circular dependency.
        @Suppress("DEPRECATION")
        val options = jvm.compilerOptions.options as KotlinJvmCompilerOptions
        val javaHome = file(System.getProperty("java.home"))
        val javaVersion = Runtime.version().feature()
        // KGP may skip metadata compilation when all targets have the same type.
        tasks.withType(KspAATask::class.java).matching { it.name == KSP_METADATA_TASK }.configureEach { task ->
            task.kspConfig.apply {
                platformType.set(KotlinPlatformType.jvm)
                libraries.setFrom(classpath)
                // sourceRoots already includes commonMain and excludes the task output.
                commonSourceRoots.setFrom()
                jdkHome.set(javaHome)
                jdkVersion.set(javaVersion)
                jvmTarget.set(options.jvmTarget.map { it.target }.orElse(JvmTarget.JVM_1_8.target))
                jvmDefaultMode.set(
                    options.jvmDefault.map { it.compilerArgument }.orElse(JvmDefaultMode.ENABLE.compilerArgument),
                )
                // KSP only configures class snapshots for its original JVM compilations.
                incremental.set(false)
            }
        }
    }

    private fun Project.configureOptions(
        kore: KoreExtension,
        compilation: Configurations?,
        androidStart: TaskProvider<GenerateKoreStart>?,
    ) {
        val plugins = pluginManager
        if (androidStart != null && kore.hostPackage != null) {
            if (mcpEnabled()) {
                guardMcpDistribution()
            }
            androidStart.configure {
                it.packageName.set(requireNotNull(applicationNamespace()))
                it.delegatePackage.set(kore.hostPackage)
            }
            return
        }
        val layer = kore.module(path).layer
        val hasApplicationPlugin = plugins.hasPlugin("application") || plugins.hasPlugin(ANDROID_APP)
        if (hasApplicationPlugin && KoreModule.infer(path).layer != null && layer != KoreLayer.App) {
            throw GradleException(
                "Kore ($path): the application plugin does not match layer $layer. " +
                    "Declare kore { app() } or move the module to :apps:<name>.",
            )
        }
        if (plugins.hasPlugin("com.android.library") && !plugins.hasPlugin(KOTLIN_MULTIPLATFORM)) {
            throw GradleException("Kore ($path): Android libraries require Kotlin Multiplatform.")
        }
        if (!plugins.hasPlugin(KSP)) {
            throw GradleException(
                "Kore ($path) requires KSP. Declare id(\"$KSP\") with a Kotlin-compatible version " +
                    "in plugins {}, or use apply false to make it available on the classpath.",
            )
        }
        val configurations = when {
            androidStart != null -> Configurations("implementation", "ksp", "testImplementation")
                .also { addKoreDependency(it.processor, "kore-compiler") }
            else -> compilation ?: throw GradleException(
                "Kore ($path) requires $KOTLIN_MULTIPLATFORM, $KOTLIN_JVM or $ANDROID_APP with built-in Kotlin.",
            )
        }
        if (layer == KoreLayer.Domain || layer == KoreLayer.Navigation) {
            addKoreDependency(configurations.runtime, "kore-annotations")
            // The KSP-generated registration code uses Module and the Koin DSL.
            dependencies.add(configurations.runtime, "io.insert-koin:koin-core:${versions.getProperty("koinVersion")}")
        } else {
            addKoreDependency(configurations.runtime, "kore")
        }
        if (layer != KoreLayer.Navigation) {
            addKoreDependency(configurations.runtime, "kore-output")
        }
        addKoreDependency(configurations.runtime, "kore-sync")
        val structured = kore.hasStructuredLayer(path)
        if (kore.withCompose || (structured && (layer == KoreLayer.Ui || layer == KoreLayer.App))) {
            addKoreDependency(configurations.runtime, "kore-compose")
        }
        if (structured && (layer == KoreLayer.Ui || layer == KoreLayer.App)) {
            addKoreDependency(configurations.runtime, "kore-navigation")
        }
        if (kore.withTesting) {
            addKoreDependency(configurations.test, "kore-test")
        }
        if (kore.withNetworking) {
            addKoreDependency(configurations.runtime, "kore-networking")
        }

        val app = layer == KoreLayer.App || (layer == null && hasApplicationPlugin)
        val packageName = kore.packageName.orNull
            ?.trim()
            ?.takeIf { it.isNotEmpty() } ?: androidNamespace()?.takeIf { it.isNotBlank() }
            ?: group.toString().trim().takeIf { it.isNotEmpty() }
        if (app && packageName == null) {
            throw GradleException(
                "Kore ($path): the app needs a package name. Set kore { packageName.set(\"com.example.app\") }, " +
                    "the Android namespace or the project group.",
            )
        }
        extensions.getByType(KspExtension::class.java).apply {
            arg("kore.moduleId", path)
            if (app) {
                arg("kore.app", "true")
                arg("kore.start", "false")
            } else if (layer != null) {
                arg("kore.app", "false")
            }
            arg("kore.package", packageName.orEmpty())
            arg("kore.exclude", kore.excludedIds.joinToString(","))
        }
        val mcp = mcpEnabled()
        if (mcp && androidStart == null && (app || layer == null || layer == KoreLayer.Ui)) {
            addKoreDependency(configurations.runtime, "kore-driver")
        }
        if (app) {
            val start = androidStart ?: registerKotlinStart()
            val appPackage = requireNotNull(packageName)
            start.configure { it.packageName.set(appPackage) }
            if (mcp) {
                guardMcpDistribution()
            }
            if (androidStart == null && mcp) {
                val version = versions.getProperty("koreVersion")
                val kmp = plugins.hasPlugin(KOTLIN_MULTIPLATFORM)
                start.configure {
                    it.mcp.set(true)
                    it.mcpExpect.set(kmp)
                }
                if (kmp) {
                    configureKmpMcp(appPackage, version)
                } else {
                    addMcpDependencies(configurations.runtime, version)
                    val bridge = registerMcpSource(
                        "Jvm",
                        providers.provider { appPackage },
                        version,
                        hasJvm = providers.provider { true },
                        actual = false,
                        enabled = true,
                    )
                    extensions
                        .getByType(KotlinJvmProjectExtension::class.java)
                        .sourceSets
                        .getByName("main")
                        .kotlin
                        .srcDir(bridge.flatMap { it.outputDirectory })
                    tasks.named("prepareKotlinIdeaImport").configure { it.dependsOn(bridge) }
                }
            }
            if (androidStart != null) {
                registerKoreSpecWithoutJvm()
            }
            pluginManager.withPlugin(KOTLIN_JVM) {
                registerJvmKoreSpec(appPackage)
            }
            pluginManager.withPlugin(KOTLIN_MULTIPLATFORM) {
                registerMultiplatformKoreSpec(appPackage)
            }
        } else {
            androidStart?.configure { it.enabled = false }
        }
    }

    private fun Project.registerStart(): TaskProvider<GenerateKoreStart> {
        val directory = layout.buildDirectory.dir("generated/kore/start/kotlin")
        return tasks.register("generateKoreStart", GenerateKoreStart::class.java) { task ->
            task.description = "Generates the app's startKore functions."
            task.outputDirectory.set(directory)
            task.mcp.convention(false)
            task.mcpExpect.convention(false)
        }
    }

    private fun Project.registerKotlinStart(): TaskProvider<GenerateKoreStart> {
        val start = registerStart()
        val sources = if (pluginManager.hasPlugin(KOTLIN_MULTIPLATFORM)) {
            extensions.getByType(KotlinMultiplatformExtension::class.java).sourceSets.getByName("commonMain")
        } else {
            extensions.getByType(KotlinJvmProjectExtension::class.java).sourceSets.getByName("main")
        }
        sources.kotlin.srcDir(start.flatMap { it.outputDirectory })

        // KGP registers the multiplatform import task on demand.
        val name = "prepareKotlinIdeaImport"
        val prepare = if (name in tasks.names) tasks.named(name) else tasks.register(name)
        prepare.configure { it.dependsOn(start) }
        return start
    }

    private fun Project.addKoreDependency(
        configuration: String,
        artifact: String,
    ) {
        dependencies.add(configuration, "com.keltam.kore:$artifact:${versions.getProperty("koreVersion")}")
    }

    // Access AGP APIs only when the plugin is applied.
    private fun Project.androidNamespace(): String? = when {
        pluginManager.hasPlugin(ANDROID_APP) -> applicationNamespace()
        pluginManager.hasPlugin("com.android.library") -> libraryNamespace()
        pluginManager.hasPlugin("com.android.kotlin.multiplatform.library") -> multiplatformAndroidNamespace()
        else -> null
    }

    private data class Configurations(
        val runtime: String,
        val processor: String,
        val test: String,
    )

    internal companion object {
        const val MINIMUM_GRADLE = "9.6.0"
        const val ANDROID_APP = "com.android.application"
        const val KSP = "com.google.devtools.ksp"
        const val KOTLIN_JVM = "org.jetbrains.kotlin.jvm"
        const val KOTLIN_MULTIPLATFORM = "org.jetbrains.kotlin.multiplatform"
        const val KSP_METADATA_TASK = "kspCommonMainKotlinMetadata"
        val versions = Properties().apply {
            checkNotNull(KorePlugin::class.java.getResourceAsStream("/kore-plugin.properties")) {
                "Missing kore-plugin.properties on the Kore plugin classpath."
            }.use { load(it) }
        }
    }
}
