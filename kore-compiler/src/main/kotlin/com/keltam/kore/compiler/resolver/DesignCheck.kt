package com.keltam.kore.compiler.resolver

import com.google.devtools.ksp.processing.Resolver
import com.google.devtools.ksp.symbol.KSDeclaration
import com.google.devtools.ksp.symbol.KSFile
import com.keltam.kore.compiler.KoreNames
import java.io.File

/** Ejecuta las reglas del design system sobre las fuentes originales de la compilación. */
internal object DesignCheck {
    fun validate(
        resolver: Resolver,
        logger: TrackingLogger,
        options: Map<String, String>,
    ) {
        if (options["kore.design"] != "true" || options["kore.designCheck"].equals(
                "off",
                ignoreCase = true,
            )
        ) {
            return
        }
        val layer = options["kore.layer"]?.lowercase()
        if (layer !in setOf("design", "ui", "app")) {
            return
        }

        val generated = options["kore.buildDir"]?.let { File(it).toPath().normalize() }
        val files = resolver
            .getAllFiles()
            .filter { source ->
                source.fileName.endsWith(".kt") &&
                    generated?.let { File(source.filePath).toPath().normalize().startsWith(it) } != true
            }.toList()

        fun report(
            file: KSFile,
            line: Int,
            message: String,
            ambiguous: Boolean = false,
        ) {
            val diagnostic = "${file.fileName}:$line $message"
            when {
                ambiguous -> logger.warn("[Kore] $diagnostic No se pudo determinar la identidad con certeza.", file)
                options["kore.designCheck"].equals(
                    "warn",
                    ignoreCase = true,
                ) -> logger.warn("[Kore] $diagnostic", file)
                else -> logger.error(diagnostic, file)
            }
        }
        if (layer == "design") {
            DesignDeclarations.validate(files) { file, line, message -> report(file, line, message) }
        } else {
            val moduleNames = files
                .asSequence()
                .flatMap { it.declarations }
                .filter { it.qualifiedName != null }
                .groupBy { it.qualifiedName?.asString().orEmpty() }
            val annotatedDeclarations = resolver
                .getSymbolsWithAnnotation(
                    KoreNames.OUTSIDE_THEME,
                    inDepth = true,
                ).filterIsInstance<KSDeclaration>()
                .groupBy { it.containingFile }
            for (file in files) {
                val source = File(file.filePath).readText()
                DesignSourceRules(source, file, resolver, moduleNames, annotatedDeclarations[file].orEmpty()) {
                    line, message, ambiguous ->
                    report(file, line, message, ambiguous)
                }.validate()
            }
        }
    }
}
