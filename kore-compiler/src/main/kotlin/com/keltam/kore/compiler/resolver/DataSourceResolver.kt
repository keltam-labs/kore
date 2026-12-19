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
                fqn = KoreNames.DATA_SOURCE,
            ) !=
                null
        }.toList()

    fun validateAnnotation(
        declaration: KSClassDeclaration,
        logger: TrackingLogger,
    ) {
        if (declaration.classKind == ClassKind.ANNOTATION_CLASS &&
            declaration.findAnnotation(fqn = KoreNames.DATA_SOURCE) != null &&
            !LayerNames.isDataSourceAnnotation(name = declaration.simpleName.asString())
        ) {
            logger.error(
                message = "La anotación @DataSource ${declaration.displayName()} debe terminar en DS",
                symbol = declaration,
            )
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
        logger.error(
            message = "${declaration.displayName()} lleva más de una anotación de fuente de datos: $names",
            symbol = declaration,
        )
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
        val remote = declaration.findAnnotation(fqn = KoreNames.REMOTE_DS)
        if (remote?.arguments?.any { it.name?.asString() == "client" && !it.isDefault() } == true) {
            logger.error(
                message = "@RemoteDS $name solo admite client en una interfaz",
                symbol = declaration,
            )
            return null
        }
        val params = declaration.constructorParams(
            annotation = "@${names.first()}",
            logger = logger,
        )
        if (names.size > 1) {
            reportMultiple(
                declaration = declaration,
                annotations = annotations,
                logger = logger,
            )
            return null
        }
        val suffix = names.single()
        if (!LayerNames.matchesDataSource(
                name = declaration.simpleName.asString(),
                annotation = suffix,
            )
        ) {
            logger.error(
                message = "La fuente de datos $name debe terminar en $suffix",
                symbol = declaration,
            )
            return null
        }
        return params?.let { declaration.factoryDefinition(params = it) }
    }
}
