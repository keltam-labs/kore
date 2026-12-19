package com.keltam.kore.compiler

import com.tschuchort.compiletesting.JvmCompilationResult
import com.tschuchort.compiletesting.KotlinCompilation
import com.tschuchort.compiletesting.KotlinCompilation.ExitCode
import com.tschuchort.compiletesting.SourceFile
import com.tschuchort.compiletesting.configureKsp
import com.tschuchort.compiletesting.sourcesGeneratedBySymbolProcessor
import org.jetbrains.kotlin.compiler.plugin.ExperimentalCompilerApi
import java.io.File
import java.io.OutputStream
import kotlin.test.assertContains
import kotlin.test.assertEquals

/**
 * Compila [sources] con KSP y el procesador de Kore. Por defecto ve el classpath de los tests (`kore`, `kore-sync` y `kore-networking`
 * reales, su variante de escritorio) más [classpath]; con [inheritClassPath] en `false`, solo [classpath].
 */
@OptIn(ExperimentalCompilerApi::class)
internal fun compile(
    vararg sources: SourceFile,
    classpath: List<File> = emptyList(),
    inheritClassPath: Boolean = true,
    options: Map<String, String> = emptyMap(),
    configure: KotlinCompilation.() -> Unit = {},
): JvmCompilationResult = KotlinCompilation()
    .apply {
        this.sources = sources.toList()
        this.inheritClassPath = inheritClassPath
        classpaths = classpath
        // kore está compilado para JVM 17: con el destino por defecto no se podrían insertar sus funciones inline.
        jvmTarget = "17"
        messageOutputStream = OutputStream.nullOutputStream()
        configureKsp {
            symbolProcessorProviders += KoreProcessorProvider()
            processorOptions.putAll(from = options)
        }
        configure()
    }.compile()

/** Que compilar [sources] falla con el error de Kore [expected]. */
@OptIn(ExperimentalCompilerApi::class)
internal fun assertError(
    expected: String,
    vararg sources: SourceFile,
    classpath: List<File> = emptyList(),
) {
    val result = compile(
        *sources,
        classpath = classpath,
    )

    assertEquals(
        expected = ExitCode.COMPILATION_ERROR,
        actual = result.exitCode,
        message = result.messages,
    )
    assertContains(
        charSequence = result.messages,
        other = "[Kore] $expected",
    )
}

/** Los archivos que genera Kore, por ruta relativa a la raíz de fuentes de Kotlin. */
@OptIn(ExperimentalCompilerApi::class)
internal fun JvmCompilationResult.generatedFiles(): Map<String, String> {
    // kctfork ubica ksp/sources junto al directorio de clases de la compilación.
    val root = outputDirectory.parentFile.resolve(relative = "ksp/sources/kotlin")
    return sourcesGeneratedBySymbolProcessor.associate { file ->
        file.relativeTo(base = root).invariantSeparatorsPath to file.readText()
    }
}

/** Atajo para compilaciones sin homónimos. Si los hay, muestra las rutas para elegir explícitamente. */
@OptIn(ExperimentalCompilerApi::class)
internal fun JvmCompilationResult.generatedFilesByName(): Map<String, String> =
    generatedFiles().entries.groupBy { it.key.substringAfterLast(delimiter = '/') }.mapValues { (name, files) ->
        check(value = files.size == 1) { "Nombre ambiguo $name en ${files.map { it.key }}" }
        files.single().value
    }

/** Corre `run()` del `object` [className] compilado y devuelve lo que retorna. */
@OptIn(ExperimentalCompilerApi::class)
internal fun JvmCompilationResult.run(className: String): String {
    val type = classLoader.loadClass(className)
    val instance = type.getField("INSTANCE").get(null)
    return type.getMethod("run").invoke(instance) as String
}
