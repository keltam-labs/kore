package com.gucodero.kore.compiler.resolver

import com.google.devtools.ksp.processing.Resolver
import com.google.devtools.ksp.symbol.KSAnnotation
import com.gucodero.kore.compiler.KoreNames
import com.gucodero.kore.compiler.model.KoreManifestSpec
import com.gucodero.kore.compiler.model.KtorfitManifestSpec
import com.gucodero.kore.compiler.model.KtorfitRequirement
import com.gucodero.kore.compiler.model.RemoteClientRequirement
import com.squareup.kotlinpoet.ClassName

/** Lo que la app lee del manifiesto de una feature. */
internal sealed interface ManifestLookup {
    /** El manifiesto, con sus instancias de Ktorfit si las tiene. */
    data class Found(val manifest: KoreManifestSpec) : ManifestLookup

    /** No está: su módulo Gradle no es una dependencia de la app, no corre Kore, o la clase no es un `@KoreModule`. */
    data object Missing : ManifestLookup

    /** La feature usa `kore-ktorfit`, pero la app no lo tiene y no puede leer su `@KtorfitManifest`. */
    data object KtorfitUnreadable : ManifestLookup

    /** La app no puede leer el manifiesto de clientes HTTP de la feature. */
    data object HttpClientUnreadable : ManifestLookup
}

/** Lee del classpath el manifiesto de un `@KoreModule` que lista la app. */
internal object ManifestResolver {

    fun resolve(resolver: Resolver, module: ClassName): ManifestLookup {
        val manifestClass = KoreManifestSpec.manifestClassOf(module)
        val declaration = resolver.getClassDeclarationByName(resolver.getKSNameFromString(manifestClass.canonicalName))
            ?: return ManifestLookup.Missing
        declaration.findAnnotation(KoreNames.KORE_MANIFEST) ?: return ManifestLookup.Missing

        val httpManifest = KoreNames.HTTP_CLIENT_MANIFEST
        val httpAnnotation = declaration.annotations.firstOrNull { it.shortName.asString() == httpManifest.simpleName }
        val httpClients = if (httpAnnotation == null) {
            emptyList()
        } else {
            val type = httpAnnotation.annotationType.resolve()
            if (type.isError || type.declaration.qualifiedName?.asString() != httpManifest.canonicalName) {
                return ManifestLookup.HttpClientUnreadable
            }
            httpAnnotation.strings("provided").map { it.ifEmpty { null } }
        }

        val remoteClients = httpAnnotation?.strings("required").orEmpty()
            .zip(httpAnnotation?.strings("requiredBy").orEmpty()) { name, contract ->
                RemoteClientRequirement(name.ifEmpty { null }, contract)
            }
        val ktorfitShortName = KoreNames.KTORFIT_MANIFEST_CLASS.simpleName
        val ktorfitAnnotation = declaration.annotations.firstOrNull { it.shortName.asString() == ktorfitShortName }
            ?: return ManifestLookup.Found(KoreManifestSpec(module, httpClients = httpClients, remoteClients = remoteClients))
        val type = ktorfitAnnotation.annotationType.resolve()
        if (type.isError || type.declaration.qualifiedName?.asString() != KoreNames.KTORFIT_MANIFEST) {
            return ManifestLookup.KtorfitUnreadable
        }
        val requiredBy = ktorfitAnnotation.strings("requiredBy")
        val required = ktorfitAnnotation.strings("required")
        val ktorfit = KtorfitManifestSpec(
            provided = ktorfitAnnotation.strings("provided").map { it.ifEmpty { null } },
            required = requiredBy.zip(required) { api, name -> KtorfitRequirement(api = api, name = name.ifEmpty { null }) },
        )
        return ManifestLookup.Found(KoreManifestSpec(module, ktorfit, httpClients, remoteClients))
    }

}

internal fun KSAnnotation.strings(name: String): List<String> =
    (argument(name) as? List<*>).orEmpty().filterIsInstance<String>()
