package com.keltam.kore.compiler.resolver

import com.google.devtools.ksp.processing.Resolver
import com.google.devtools.ksp.symbol.KSAnnotation
import com.keltam.kore.compiler.KoreNames
import com.keltam.kore.compiler.model.KoreManifestSpec
import com.keltam.kore.compiler.model.RemoteClientRequirement
import com.squareup.kotlinpoet.ClassName

/** Lo que la app lee del manifiesto de una feature. */
internal sealed interface ManifestLookup {
    data class Found(
        val manifest: KoreManifestSpec,
    ) : ManifestLookup

    /** No está: su módulo Gradle no es una dependencia de la app, no corre Kore, o la clase no es un `@KoreModule`. */
    data object Missing : ManifestLookup

    /** La app no puede leer el manifiesto de clientes HTTP de la feature. */
    data object HttpClientUnreadable : ManifestLookup
}

/** Lee del classpath el manifiesto de un `@KoreModule` que lista la app. */
internal object ManifestResolver {
    fun resolve(
        resolver: Resolver,
        module: ClassName,
    ): ManifestLookup {
        val manifestClass = KoreManifestSpec.manifestClassOf(module = module)
        val declaration =
            resolver.getClassDeclarationByName(name = resolver.getKSNameFromString(name = manifestClass.canonicalName))
                ?: return ManifestLookup.Missing
        declaration.findAnnotation(fqn = KoreNames.KORE_MANIFEST) ?: return ManifestLookup.Missing

        val httpManifest = KoreNames.HTTP_CLIENT_MANIFEST
        val httpAnnotation = declaration.annotations.firstOrNull { it.shortName.asString() == httpManifest.simpleName }
        val httpClients = if (httpAnnotation == null) {
            emptyList()
        } else {
            val type = httpAnnotation.annotationType.resolve()
            if (type.isError || type.declaration.qualifiedName?.asString() != httpManifest.canonicalName) {
                return ManifestLookup.HttpClientUnreadable
            }
            httpAnnotation.strings(name = "provided").map { it.ifEmpty { null } }
        }

        val remoteClientModules = httpAnnotation?.strings(name = "requiredIn").orEmpty()
        val remoteClients = httpAnnotation
            ?.strings(name = "required")
            .orEmpty()
            .zip(other = httpAnnotation?.strings(name = "requiredBy").orEmpty())
            .mapIndexed { index, (name, contract) ->
                RemoteClientRequirement(
                    client = name.ifEmpty { null },
                    contract = contract,
                    module = remoteClientModules.getOrElse(index = index) { module.canonicalName },
                )
            }
        return ManifestLookup.Found(
            manifest = KoreManifestSpec(
                module = module,
                httpClients = httpClients,
                remoteClients = remoteClients,
            ),
        )
    }
}

internal fun KSAnnotation.strings(name: String): List<String> =
    (argument(name = name) as? List<*>).orEmpty().filterIsInstance<String>()
