package com.keltam.kore.gradle

import groovy.json.JsonOutput
import groovy.json.JsonSlurper
import org.gradle.api.DefaultTask
import org.gradle.api.GradleException
import org.gradle.api.Project
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.provider.Property
import org.gradle.api.provider.Provider
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.Optional
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.OutputFile
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.api.tasks.TaskProvider
import org.gradle.work.DisableCachingByDefault
import org.jetbrains.kotlin.gradle.dsl.KotlinMultiplatformExtension
import org.jetbrains.kotlin.gradle.plugin.KotlinCompilation
import org.jetbrains.kotlin.gradle.plugin.KotlinPlatformType
import java.io.File
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.attribute.PosixFileAttributeView
import java.nio.file.attribute.PosixFilePermissions
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.HexFormat
import java.util.Properties
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

internal fun Project.mcpEnabled(): Boolean {
    val local = providers.fileContents(rootProject.layout.projectDirectory.file("local.properties")).asText
    val setting = providers.gradleProperty("kore.mcp").orNull ?: local.orNull?.let { contents ->
        Properties().apply { load(contents.reader()) }.getProperty("kore.mcp")
    }
    return when (setting?.trim()) {
        null, "false" -> false
        "true" -> true
        else -> throw GradleException("kore.mcp debe ser true o false.")
    }
}

private fun Project.mcpConfiguration(): Map<*, *> {
    val configuration = providers.fileContents(rootProject.layout.projectDirectory.file("kore.json")).asText.orNull
        ?: return emptyMap<String, Any>()
    return JsonSlurper().parseText(configuration) as? Map<*, *>
        ?: throw GradleException("kore.json debe contener un objeto.")
}

private fun mcpPort(configuration: Map<*, *>): Int {
    val mcp = configuration["mcp"] ?: return 37941
    if (mcp !is Map<*, *>) {
        throw GradleException("kore.json: mcp debe ser un objeto.")
    }
    if ("port" !in mcp) {
        return 37941
    }
    return (mcp["port"] as? Int)?.takeIf { it in 1..65535 }
        ?: throw GradleException("kore.json: mcp.port debe ser un entero entre 1 y 65535.")
}

internal fun mcpProjectId(
    basePackage: String,
    name: String,
): String {
    val digest = MessageDigest.getInstance("SHA-256").digest("$basePackage\u0000$name".toByteArray())
    return HexFormat.of().formatHex(digest, 0, 16)
}

internal fun mcpProjectKey(
    token: String,
    projectId: String,
): String {
    val algorithm = "HmacSHA256"
    val mac = Mac.getInstance(algorithm)
    mac.init(SecretKeySpec(token.toByteArray(), algorithm))
    return HexFormat.of().formatHex(mac.doFinal("kore-mcp|$projectId".toByteArray()))
}

internal fun Project.mcpToken(): File {
    val directory = File(System.getProperty("user.home"), ".kore/mcp").toPath()
    val privateDirectory = PosixFilePermissions.fromString("rwx------")
    val privateFile = PosixFilePermissions.fromString("rw-------")
    val existingDirectory = generateSequence(directory) { it.parent }.first { Files.isDirectory(it, NOFOLLOW_LINKS) }
    val posix = Files.getFileStore(existingDirectory).supportsFileAttributeView(PosixFileAttributeView::class.java)
    if (posix) {
        Files.createDirectories(directory, PosixFilePermissions.asFileAttribute(privateDirectory))
    } else {
        Files.createDirectories(directory)
    }
    require(
        Files.isDirectory(directory, NOFOLLOW_LINKS) &&
            (!posix || Files.getPosixFilePermissions(directory, NOFOLLOW_LINKS) == privateDirectory),
    ) {
        "El directorio del token MCP debe tener permisos 0700."
    }
    val token = directory.resolve("token")
    if (Files.notExists(token, NOFOLLOW_LINKS)) {
        val bytes = ByteArray(32).also(SecureRandom()::nextBytes)
        val temporary = if (posix) {
            Files.createTempFile(directory, ".token-", "", PosixFilePermissions.asFileAttribute(privateFile))
        } else {
            Files.createTempFile(directory, ".token-", "")
        }
        try {
            Files.writeString(temporary, HexFormat.of().formatHex(bytes) + "\n")
            try {
                Files.createLink(token, temporary)
            } catch (_: FileAlreadyExistsException) {
                // Otro proceso publicó su token primero.
            }
        } finally {
            Files.deleteIfExists(temporary)
        }
    }
    require(
        Files.isRegularFile(token, NOFOLLOW_LINKS) &&
            (!posix || Files.getPosixFilePermissions(token, NOFOLLOW_LINKS) == privateFile),
    ) {
        "El token MCP debe ser un archivo regular con permisos 0600."
    }
    return token.toFile()
}

@DisableCachingByDefault(because = "Las fuentes de desarrollo pueden contener la clave MCP del proyecto")
abstract class GenerateKoreMcp : DefaultTask() {
    @get:Input abstract val packageName: Property<String>

    @get:Input abstract val appName: Property<String>

    @get:Input abstract val appVersion: Property<String>

    @get:Input abstract val projectId: Property<String>

    @get:Input abstract val port: Property<Int>

    @get:Input abstract val hasJvm: Property<Boolean>

    @get:Input abstract val actual: Property<Boolean>

    @get:InputFile
    @get:Optional
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val tokenFile: RegularFileProperty

    @get:OutputDirectory abstract val outputDirectory: DirectoryProperty

    @TaskAction
    fun generate() {
        val directory = outputDirectory.get().asFile
        directory.mkdirs()
        val targetPackage = kotlinPackage(packageName.get())
        val token = tokenFile.orNull
            ?.asFile
            ?.readText()
            ?.trim()
        val modifier = if (actual.get()) "actual " else ""
        val body = if (token == null) {
            "Unit"
        } else {
            require(token.length >= 64 && token.length % 2 == 0 && token.all { it in "0123456789abcdefABCDEF" }) {
                "El token MCP debe contener al menos 32 bytes en hexadecimal."
            }
            val project = projectId.get()
            val key = mcpProjectKey(token, project)
            val name = kotlinString(appName.get())
            val version = kotlinString(appVersion.get())
            """
            com.keltam.kore.mcp.startKoreMcp(koin, $name, $version, ${port.get()}, "$project", "$key", ${hasJvm.get()})
            Unit
            """.trimIndent()
        }
        directory.resolve("KoreMcpStart.kt").writeText(
            "package $targetPackage\n\n" +
                (if (token == null) "" else "@OptIn(com.keltam.kore.KoreInternalApi::class)\n") +
                "internal ${modifier}fun startKoreBridge(koin: org.koin.core.Koin) {\n" +
                body.prependIndent("    ") + "\n}\n",
        )
    }

    private fun kotlinString(value: String): String = JsonOutput.toJson(value).replace("$", "\\$")
}

internal fun kotlinPackage(
    name: String,
    option: String = "kore.package",
): String = name.split('.').joinToString(".") { segment ->
    require(segment.isNotBlank() && segment.none { it in "/\\`" || it.isISOControl() }) {
        "$option: «$name» no es un paquete válido."
    }
    "`$segment`"
}

internal fun Project.registerMcpSource(
    suffix: String,
    packageName: Provider<String>,
    artifactVersion: String,
    hasJvm: Provider<Boolean>,
    actual: Boolean,
    enabled: Boolean,
): TaskProvider<GenerateKoreMcp> {
    val token = if (enabled) mcpToken() else null
    val configuration = if (enabled) mcpConfiguration() else emptyMap<String, Any>()
    val port = mcpPort(configuration)
    val projectId = if (enabled) {
        mcpProjectId((configuration["basePackage"] as? String).orEmpty(), (configuration["name"] as? String).orEmpty())
    } else {
        ""
    }
    val appVersion = version.toString().takeUnless { it == "unspecified" } ?: artifactVersion
    val appName = rootProject.name
    val output = layout.buildDirectory.dir("generated/kore/mcp/$suffix")
    return tasks.register("generate${suffix}KoreMcp", GenerateKoreMcp::class.java) {
        it.packageName.set(packageName)
        it.appName.set(appName)
        it.appVersion.set(appVersion)
        it.projectId.set(projectId)
        it.port.set(port)
        it.hasJvm.set(hasJvm)
        it.actual.set(actual)
        it.tokenFile.fileValue(token)
        it.outputDirectory.set(output)
    }
}

internal fun Project.addMcpDependencies(
    configuration: String,
    version: String,
) {
    dependencies.add(configuration, "com.keltam.kore:kore-mcp:$version")
}

internal fun Project.configureKmpMcp(
    packageName: String,
    version: String,
) {
    val kotlin = extensions.getByType(KotlinMultiplatformExtension::class.java)
    val targets = kotlin.targets.filter { it.platformType != KotlinPlatformType.common }
    val hasJvm = targets.any { it.platformType == KotlinPlatformType.jvm && !it.isMultiplatformAndroidIfPresent(this) }
    val appPackage = providers.provider { packageName }
    val appHasJvm = providers.provider { hasJvm }
    for (target in targets) {
        val sources = target.compilations.getByName(KotlinCompilation.MAIN_COMPILATION_NAME).defaultSourceSet
        val enabled = !target.isMultiplatformAndroidIfPresent(this) && target.platformType in
            setOf(KotlinPlatformType.jvm, KotlinPlatformType.js, KotlinPlatformType.wasm)
        if (enabled) {
            addMcpDependencies(sources.implementationConfigurationName, version)
        }
        val suffix = target.name.replaceFirstChar { it.uppercaseChar() }
        val generated = registerMcpSource(
            suffix,
            appPackage,
            version,
            appHasJvm,
            actual = true,
            enabled = enabled,
        )
        sources.kotlin.srcDir(generated.flatMap { it.outputDirectory })
        tasks.named("prepareKotlinIdeaImport").configure { it.dependsOn(generated) }
    }
}

internal fun org.jetbrains.kotlin.gradle.plugin.KotlinTarget.isMultiplatformAndroidIfPresent(project: Project) =
    platformType == KotlinPlatformType.androidJvm ||
        (project.pluginManager.hasPlugin("com.android.kotlin.multiplatform.library") && isMultiplatformAndroidTarget())

@DisableCachingByDefault(because = "Genera un manifiesto pequeño para la variante depurable")
abstract class GenerateKoreMcpManifest : DefaultTask() {
    @get:OutputFile abstract val manifest: RegularFileProperty

    @TaskAction
    fun generate() {
        val file = manifest.get().asFile
        file.parentFile.mkdirs()
        file.writeText(
            """
            <manifest xmlns:android="http://schemas.android.com/apk/res/android">
                <uses-permission android:name="android.permission.INTERNET" />
                <application android:usesCleartextTraffic="true" />
            </manifest>
            """.trimIndent(),
        )
    }
}

internal fun Project.guardMcpDistribution(blocked: (String) -> Boolean = ::isMcpDistributionTask) {
    val start = gradle.startParameter
    val currentDir = start.currentDir
        .toPath()
        .toAbsolutePath()
        .normalize()
    val invocationPath = rootProject.allprojects
        .filter {
            currentDir.startsWith(
                it.projectDir
                    .toPath()
                    .toAbsolutePath()
                    .normalize(),
            )
        }.maxByOrNull { it.projectDir.toPath().nameCount }
        ?.path ?: ":"
    val prefix = invocationPath.trimEnd(':')
    for (requested in start.taskNames) {
        val name = requested.substringAfterLast(':')
        if (!blocked(name)) {
            continue
        }
        val applies = when {
            requested.startsWith(':') -> requested == taskPath(name)
            ':' in requested -> "$prefix:$requested" == taskPath(name)
            else -> path == invocationPath || path.startsWith("$prefix:")
        }
        if (applies) {
            throw GradleException("Kore ($path): desactiva kore.mcp para empaquetar ($name).")
        }
    }
    tasks.configureEach { task ->
        if (blocked(task.name)) {
            task.onlyIf("kore.mcp debe estar desactivado para distribuir") { candidate ->
                candidate.logger.warn("Kore (${candidate.path}): se omite la distribución con kore.mcp activo.")
                false
            }
        }
    }
}

private fun Project.taskPath(name: String): String = "${path.trimEnd(':')}:$name"

private val desktopFormats =
    listOf("dmg", "msi", "exe", "deb", "rpm", "pkg", "distributionforcurrentos", "uberjarforcurrentos")

private val jvmDistributions = setOf(
    "distzip",
    "disttar",
    "installdist",
    "shadowjar",
    "shadowdistzip",
    "shadowdisttar",
    "installshadowdist",
)

/** Tareas de distribución de Desktop, Web, JVM, Android e iOS. */
internal fun isMcpDistributionTask(name: String): Boolean {
    val task = name.lowercase()
    return (task.startsWith("package") && desktopFormats.any { task.endsWith(it) }) ||
        task.startsWith("createdistributable") || task.startsWith("createreleasedistributable") ||
        task.startsWith("proguardrelease") ||
        task.endsWith("browserdistribution") || "browserproductionwebpack" in task ||
        task in jvmDistributions ||
        task == "assemblerelease" || task == "bundlerelease" ||
        (task.startsWith("package") && "release" in task) ||
        task.startsWith("linkrelease")
}
