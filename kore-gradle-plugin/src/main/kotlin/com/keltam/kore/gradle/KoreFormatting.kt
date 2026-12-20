package com.keltam.kore.gradle

import com.diffplug.gradle.spotless.SpotlessExtension
import org.gradle.api.Project
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.provider.ValueSource
import org.gradle.api.provider.ValueSourceParameters
import java.io.File
import java.security.MessageDigest
import java.util.HexFormat
import java.util.Properties

internal fun Project.configureKoreFormatting(
    kore: KoreExtension,
    versions: Properties,
) {
    afterEvaluate {
        if (!kore.formatting) {
            return@afterEvaluate
        }
        // Spotless registers the task when the format is declared. Avoid duplicate ktlint steps and preserve
        // user targets. Kore's root format already covers subprojects.
        if ("spotlessKotlin" in tasks.names || "spotlessKotlin" in rootProject.tasks.names) {
            return@afterEvaluate
        }
        pluginManager.apply("com.diffplug.spotless")
        val format = extensions.getByType(SpotlessExtension::class.java)
        val rules = listOf("com.keltam.kore:kore-ktlint-rules:${versions.getProperty("koreVersion")}")
        // Spotless passes this file as EditorConfigDefaults. ktlint resolves the user's hierarchy and patterns
        // for each file. Only rule overrides take precedence.
        val defaults = providers
            .of(KoreEditorConfig::class.java) {
                it.parameters.directory.set(layout.projectDirectory.dir(".gradle/kore"))
            }.get()
        format.kotlin {
            it.target("src/**/*.kt")
            val ktlint = it.ktlint(versions.getProperty("ktlintVersion")).customRuleSets(rules)
            ktlint.setEditorConfigPath(defaults)
            ktlint.editorConfigOverride(
                mapOf(
                    "ktlint_standard_indent" to "disabled",
                    "ktlint_standard_string-template-indent" to "disabled",
                    "ktlint_standard_chain-method-continuation" to "disabled",
                ),
            )
        }
        val configs = fileTree(projectDir) {
            it.include("**/.editorconfig")
            it.exclude("**/build/**")
        }
        val ancestors = generateSequence(projectDir) { directory ->
            directory.parentFile?.takeIf { it.toPath().startsWith(rootDir.toPath()) }
        }.drop(1).map { it.resolve(".editorconfig") }.toList()
        tasks.named("spotlessKotlin").configure { task ->
            task.inputs.files(configs, ancestors)
        }
    }
}

// Spotless fingerprints the file in setEditorConfigPath before tasks run. Storing it outside build lets it
// survive clean. A content-based path lets ktlint reuse the configuration without mixing versions.
internal abstract class KoreEditorConfig : ValueSource<File, KoreEditorConfig.Parameters> {
    interface Parameters : ValueSourceParameters {
        val directory: DirectoryProperty
    }

    // Gradle rechecks the path value when reusing the cache, even if the file was deleted.
    override fun obtain(): File {
        val settings = koreKotlinSettings()
        val digest = MessageDigest.getInstance("SHA-256").digest(settings.toByteArray())
        val file = parameters.directory.asFile
            .get()
            .resolve("${HexFormat.of().formatHex(digest)}/kore.editorconfig")
        if (!file.isFile || file.readText() != settings) {
            file.parentFile.mkdirs()
            file.writeText(settings)
        }
        return file
    }
}

// Use only the common section. Path exceptions such as kore*/**/*.kt belong to the repository.
private fun koreKotlinSettings(): String =
    checkNotNull(KorePlugin::class.java.getResourceAsStream("/kore.editorconfig"))
        .bufferedReader()
        .useLines { lines ->
            lines
                .dropWhile { it.trim() != "[*.{kt,kts}]" }
                .drop(1)
                .takeWhile { !it.startsWith('[') }
                .joinToString(
                    "\n",
                    prefix = "[*.{kt,kts}]\n",
                    postfix = "\n",
                )
        }
