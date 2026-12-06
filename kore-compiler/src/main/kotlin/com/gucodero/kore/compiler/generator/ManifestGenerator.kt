package com.gucodero.kore.compiler.generator

import com.gucodero.kore.compiler.KoreNames
import com.gucodero.kore.compiler.model.KoreManifestSpec
import com.squareup.kotlinpoet.AnnotationSpec
import com.squareup.kotlinpoet.FileSpec
import com.squareup.kotlinpoet.TypeSpec

/**
 * Genera, junto al `@KoreModule`, la clase que lleva su manifiesto:
 *
 * ```kotlin
 * @KoreManifest
 * public class SessionsKoreManifest
 * ```
 *
 * La app la busca por su nombre (`<Entrada>Manifest`) y la lee del classpath: si está, el módulo Gradle de la feature
 * es una dependencia y corre Kore. Con kore-ktorfit (fase 4), la anotación llevará también sus instancias de Ktorfit.
 */
internal object ManifestGenerator {

    fun generate(manifest: KoreManifestSpec): FileSpec {
        val type = TypeSpec.classBuilder(manifest.manifestClass)
            .addKdoc("Generado por Kore: el manifiesto de [%T], que lee el `@Kore` de la app.", manifest.module)
            .addAnnotation(AnnotationSpec.builder(KoreNames.KORE_MANIFEST_CLASS).build())
            .build()
        return FileSpec.builder(manifest.manifestClass)
            .addFileComment(GENERATED_FILE_COMMENT)
            .addType(type)
            .build()
    }
}
