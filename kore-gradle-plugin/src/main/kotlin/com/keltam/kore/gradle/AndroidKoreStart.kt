package com.keltam.kore.gradle

import com.android.build.api.dsl.ApplicationExtension
import com.android.build.api.dsl.KotlinMultiplatformAndroidLibraryExtension
import com.android.build.api.dsl.KotlinMultiplatformAndroidLibraryTarget
import com.android.build.api.dsl.LibraryExtension
import com.android.build.api.variant.ApplicationAndroidComponentsExtension
import com.android.build.api.variant.Component
import com.android.build.api.variant.LibraryAndroidComponentsExtension
import org.gradle.api.GradleException
import org.gradle.api.Project
import org.gradle.api.artifacts.ProjectDependency
import org.gradle.api.file.ConfigurableFileCollection
import org.gradle.api.plugins.ExtensionAware
import org.gradle.api.tasks.TaskProvider
import org.jetbrains.kotlin.gradle.dsl.KotlinMultiplatformExtension
import org.jetbrains.kotlin.gradle.plugin.KotlinPlatformType
import org.jetbrains.kotlin.gradle.plugin.KotlinTarget
import org.jetbrains.kotlin.gradle.tasks.KotlinJvmCompile

// Gradle must be able to decorate KorePlugin even when AGP is absent from the classpath.
internal object AndroidKoreStart {
    fun addGeneratedSources(
        project: Project,
        start: TaskProvider<GenerateKoreStart>,
        kore: KoreExtension,
        artifactVersion: String,
    ) {
        project.extensions.getByType(ApplicationAndroidComponentsExtension::class.java).onVariants { variant ->
            val layer = kore.module(project.path).layer
            if (layer != null && layer != KoreLayer.App && kore.hostPackage == null) {
                return@onVariants
            }
            val kotlin = variant.sources.kotlin ?: throw GradleException(
                "Kore (${project.path}): the Android app requires AGP's built-in Kotlin.",
            )
            val mcp = project.mcpEnabled()
            val suffix = variant.name.replaceFirstChar { it.uppercaseChar() }
            if (mcp && (!variant.debuggable || variant.buildType == "release")) {
                project.guardMcpDistribution { task ->
                    task.equals(
                        "assemble$suffix",
                        ignoreCase = true,
                    ) ||
                        task.equals(
                            "bundle$suffix",
                            ignoreCase = true,
                        ) ||
                        (
                            task.startsWith(
                                "package",
                                ignoreCase = true,
                            ) && task.contains(
                                suffix,
                                ignoreCase = true,
                            )
                        )
                }
            }
            val generateSources = "generate${suffix}Sources"
            val ideSources = project.tasks.matching { it.name == generateSources }
            val generated = if (variant.debuggable && variant.buildType != "release" && mcp) {
                val hasJvm = project.objects.property(Boolean::class.java).convention(false)
                val compileClasspath = variant.compileConfiguration
                project.gradle.projectsEvaluated {
                    // The shared module's targets may be configured after the launcher.
                    val hostPackage = kore.hostPackage ?: return@projectsEvaluated
                    val sharedModules = compileClasspath.allDependencies
                        .withType(ProjectDependency::class.java)
                        .mapNotNull { project.rootProject.findProject(it.path) }
                        .distinct()
                        .filter { it.extensions.findByType(KotlinMultiplatformExtension::class.java) != null }
                    val shared = sharedModules.firstOrNull {
                        val extension = it.extensions.findByType(KoreExtension::class.java)
                        (
                            extension
                                ?.packageName
                                ?.orNull
                                ?.trim()
                                ?.takeIf(String::isNotEmpty) ?: it.group.toString()
                        ) == hostPackage
                    } ?: sharedModules.singleOrNull()
                    val targets = shared?.extensions?.getByType(KotlinMultiplatformExtension::class.java)?.targets
                    hasJvm.set(
                        shared != null && targets?.any {
                            it.platformType == KotlinPlatformType.jvm && !it.isMultiplatformAndroidIfPresent(shared)
                        } == true,
                    )
                }
                val appPackage = start.flatMap { it.packageName }
                project.addMcpDependencies("${variant.name}Implementation", artifactVersion)
                project.dependencies.add(
                    "${variant.name}Implementation",
                    "com.keltam.kore:kore-driver:$artifactVersion",
                )
                val bridge = project.registerMcpSource(
                    suffix,
                    appPackage,
                    artifactVersion,
                    hasJvm = hasJvm,
                    actual = false,
                    enabled = true,
                )
                kotlin.addGeneratedSourceDirectory(bridge, GenerateKoreMcp::outputDirectory)
                ideSources.configureEach { it.dependsOn(bridge) }
                val manifest = project.tasks.register(
                    "generate${suffix}KoreMcpManifest",
                    GenerateKoreMcpManifest::class.java,
                ) {
                    it.manifest.set(
                        project.layout.buildDirectory.file(
                            "generated/kore/mcpManifest/${variant.name}/AndroidManifest.xml",
                        ),
                    )
                }
                variant.sources.manifests.addGeneratedManifestFile(manifest, GenerateKoreMcpManifest::manifest)
                project.tasks.register("generate${suffix}KoreStart", GenerateKoreStart::class.java) {
                    it.packageName.set(appPackage)
                    it.delegatePackage.set(kore.hostPackage)
                    it.mcp.set(true)
                    it.mcpExpect.set(false)
                    it.outputDirectory.set(
                        project.layout.buildDirectory.dir("generated/kore/start/${variant.name}/kotlin"),
                    )
                }
            } else {
                start
            }
            kotlin.addGeneratedSourceDirectory(generated, GenerateKoreStart::outputDirectory)

            // The IDE requests this task when syncing variant sources.
            ideSources.configureEach { it.dependsOn(generated) }
        }
    }
}

internal object AndroidModuleClasspaths {
    fun register(
        project: Project,
        classpaths: MutableSet<String>,
    ) {
        project.pluginManager.withPlugin("com.android.application") {
            project.extensions
                .getByType(ApplicationAndroidComponentsExtension::class.java)
                .onVariants { addClasspaths(it, classpaths) }
        }
        project.pluginManager.withPlugin("com.android.library") {
            project.extensions
                .getByType(LibraryAndroidComponentsExtension::class.java)
                .onVariants { addClasspaths(it, classpaths) }
        }
    }

    private fun addClasspaths(
        variant: Component,
        classpaths: MutableSet<String>,
    ) {
        classpaths.add(variant.compileConfiguration.name)
        classpaths.add(variant.runtimeConfiguration.name)
    }
}

internal fun Project.applicationNamespace(): String? = extensions.getByType(ApplicationExtension::class.java).namespace

internal fun Project.libraryNamespace(): String? = extensions.getByType(LibraryExtension::class.java).namespace

internal fun Project.multiplatformAndroidNamespace(): String? {
    val kotlin = extensions.getByType(KotlinMultiplatformExtension::class.java) as ExtensionAware
    return kotlin.extensions.getByType(KotlinMultiplatformAndroidLibraryExtension::class.java).namespace
}

internal fun KotlinTarget.isMultiplatformAndroidTarget(): Boolean = this is KotlinMultiplatformAndroidLibraryTarget

// Variants can add paths outside the DSL. Only static paths are supported.
internal fun Project.addAndroidMigrationSources(sources: ConfigurableFileCollection) {
    val directories = objects.fileCollection()
    extensions.getByType(ApplicationAndroidComponentsExtension::class.java).onVariants { variant ->
        variant.sources.kotlin?.let { directories.from(it.static) }
        variant.sources.java?.let { java ->
            directories.from(java.static)
            // kotlin-android already compiles .kt files in Java source directories. Only AGP's built-in Kotlin
            // filters by **/*.java.
            if (!usesBuiltInKotlin()) {
                return@let
            }
            val kotlinFiles = files(java.static).asFileTree.matching { it.include("**/*.kt") }
            val compile = variant.computeTaskName("compile", "Kotlin")
            tasks.withType(KotlinJvmCompile::class.java).configureEach { task ->
                if (task.name == compile) {
                    task.source(kotlinFiles)
                }
            }
        }
    }
    afterEvaluate {
        extensions.getByType(ApplicationExtension::class.java).sourceSets.forEach { sourceSet ->
            directories.from(sourceSet.kotlin.directories, sourceSet.java.directories)
        }
    }
    sources.from(directories.asFileTree.matching { it.include("**/*.kt") })
}
