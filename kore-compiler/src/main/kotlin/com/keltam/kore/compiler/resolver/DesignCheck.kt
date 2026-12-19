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
                other = "off",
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
                source.fileName.endsWith(suffix = ".kt") &&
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
                ambiguous -> logger.warn(
                    message = "[Kore] $diagnostic No se pudo determinar la identidad con certeza.",
                    symbol = file,
                )
                options["kore.designCheck"].equals(
                    other = "warn",
                    ignoreCase = true,
                ) -> logger.warn(
                    message = "[Kore] $diagnostic",
                    symbol = file,
                )
                else -> logger.error(
                    message = diagnostic,
                    symbol = file,
                )
            }
        }
        if (layer == "design") {
            DesignDeclarations.validate(
                files = files,
            ) { file, line, message ->
                report(
                    file = file,
                    line = line,
                    message = message,
                )
            }
        } else {
            val moduleNames = files
                .asSequence()
                .flatMap { it.declarations }
                .filter { it.qualifiedName != null }
                .groupBy { it.qualifiedName?.asString().orEmpty() }
            val annotatedDeclarations = resolver
                .getSymbolsWithAnnotation(
                    annotationName = KoreNames.OUTSIDE_THEME,
                    inDepth = true,
                ).filterIsInstance<KSDeclaration>()
                .groupBy { it.containingFile }
            for (file in files) {
                val source = File(file.filePath).readText()
                DesignSourceRules(
                    source = source,
                    file = file,
                    resolver = resolver,
                    moduleNames = moduleNames,
                    annotatedDeclarations = annotatedDeclarations[file].orEmpty(),
                ) {
                    line, message, ambiguous ->
                    report(
                        file = file,
                        line = line,
                        message = message,
                        ambiguous = ambiguous,
                    )
                }.validate()
            }
        }
    }
}
