package com.gucodero.kore.compiler.resolver

import com.google.devtools.ksp.processing.Resolver
import com.gucodero.kore.compiler.KoreNames
import com.gucodero.kore.compiler.model.KoreManifestSpec
import com.squareup.kotlinpoet.ClassName

/**
 * Lee del classpath el manifiesto de un `@KoreModule` que lista la app. Devuelve null si no existe: su módulo Gradle
 * no es una dependencia de la app, no corre Kore, o la clase listada no es un `@KoreModule`.
 */
internal object ManifestResolver {

    fun resolve(resolver: Resolver, module: ClassName): KoreManifestSpec? {
        val manifestClass = KoreManifestSpec.manifestClassOf(module)
        val declaration = resolver.getClassDeclarationByName(resolver.getKSNameFromString(manifestClass.canonicalName))
            ?: return null
        declaration.findAnnotation(KoreNames.KORE_MANIFEST) ?: return null
        return KoreManifestSpec(module = module)
    }
}
