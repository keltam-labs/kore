package com.keltam.kore.compiler.resolver

import com.google.devtools.ksp.isDefault
import com.google.devtools.ksp.symbol.ClassKind
import com.google.devtools.ksp.symbol.KSAnnotation
import com.google.devtools.ksp.symbol.KSClassDeclaration
import com.keltam.kore.compiler.KoreNames
import com.keltam.kore.compiler.model.LayerNames

/** Reconoce las anotaciones de fuente por su meta-anotación, incluso si vienen de otro módulo Gradle. */
internal object DataSourceResolver {
    fun annotationsOf(declaration: KSClassDeclaration): List<KSAnnotation> = declaration.annotations
        .filter { annotation ->
            annotation.annotationType.resolve().declaration.expandedDeclaration().findAnnotation(
                KoreNames.DATA_SOURCE,
            ) !=
                null
        }.toList()

    fun validateAnnotation(
        declaration: KSClassDeclaration,
        logger: TrackingLogger,
    ) {
        if (declaration.classKind == ClassKind.ANNOTATION_CLASS &&
            declaration.findAnnotation(KoreNames.DATA_SOURCE) != null &&
            !LayerNames.isDataSourceAnnotation(declaration.simpleName.asString())
        ) {
            logger.error("La anotación @DataSource ${declaration.displayName()} debe terminar en DS", declaration)
        }
    }

    fun reportMultiple(
        declaration: KSClassDeclaration,
        annotations: List<KSAnnotation>,
        logger: TrackingLogger,
    ) {
        val names = annotations.joinToString {
            "@${it.annotationType.resolve().declaration.expandedDeclaration().simpleName.asString()}"
        }
        logger.error("${declaration.displayName()} lleva más de una anotación de fuente de datos: $names", declaration)
    }

    fun resolve(
        declaration: KSClassDeclaration,
        annotations: List<KSAnnotation>,
        logger: TrackingLogger,
    ): ResolvedDefinition? {
        val names = annotations.map {
            it.annotationType
                .resolve()
                .declaration
                .expandedDeclaration()
                .simpleName
                .asString()
        }
        val name = declaration.displayName()
        val remote = declaration.findAnnotation(KoreNames.REMOTE_DS)
        if (remote?.arguments?.any { it.name?.asString() == "client" && !it.isDefault() } == true) {
            logger.error("@RemoteDS $name solo admite client en una interfaz", declaration)
            return null
        }
        val params = declaration.constructorParams("@${names.first()}", logger)
        if (names.size > 1) {
            reportMultiple(declaration, annotations, logger)
            return null
        }
        val suffix = names.single()
        if (!LayerNames.matchesDataSource(declaration.simpleName.asString(), suffix)) {
            logger.error("La fuente de datos $name debe terminar en $suffix", declaration)
            return null
        }
        return params?.let { declaration.factoryDefinition(it) }
    }
}
