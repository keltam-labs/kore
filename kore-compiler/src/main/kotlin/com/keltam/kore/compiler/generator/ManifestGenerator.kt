package com.keltam.kore.compiler.generator

import com.keltam.kore.compiler.KoreNames
import com.keltam.kore.compiler.model.KoreManifestSpec
import com.squareup.kotlinpoet.AnnotationSpec
import com.squareup.kotlinpoet.CodeBlock
import com.squareup.kotlinpoet.FileSpec
import com.squareup.kotlinpoet.TypeSpec

/**
 * Genera, junto al `@KoreModule`, la clase que lleva su manifiesto:
 *
 * ```kotlin
 * @KoreManifest
 * public class NotesKoreManifest
 * ```
 *
 * La app la busca por su nombre (`<Entrada>Manifest`) y la lee del classpath: si está, el módulo Gradle de la feature
 * es una dependencia y corre Kore.
 */
internal object ManifestGenerator {
    fun generate(manifest: KoreManifestSpec): FileSpec {
        val type = TypeSpec
            .classBuilder(className = manifest.manifestClass)
            .addKdoc(
                format = "Generado por Kore: el manifiesto de [%T], que lee el `@Kore` de la app.",
                manifest.module,
            ).addAnnotation(annotation = KoreNames.KORE_MANIFEST_CLASS)
            .apply {
                if (manifest.httpClients.isNotEmpty() || manifest.remoteClients.isNotEmpty()) {
                    addAnnotation(
                        annotationSpec = AnnotationSpec
                            .builder(type = KoreNames.HTTP_CLIENT_MANIFEST)
                            .addMember(
                                format = "provided = %L",
                                annotationArray(values = manifest.httpClients.map { it.orEmpty() }),
                            ).apply {
                                if (manifest.remoteClients.isNotEmpty()) {
                                    addMember(
                                        format = "required = %L",
                                        annotationArray(values = manifest.remoteClients.map { it.client.orEmpty() }),
                                    )
                                    addMember(
                                        format = "requiredBy = %L",
                                        annotationArray(values = manifest.remoteClients.map { it.contract }),
                                    )
                                    addMember(
                                        format = "requiredIn = %L",
                                        annotationArray(values = manifest.remoteClients.map { it.module }),
                                    )
                                }
                            }.build(),
                    )
                }
            }.build()
        return FileSpec
            .builder(className = manifest.manifestClass)
            .addFileComment(format = GENERATED_FILE_COMMENT)
            .addAnnotation(annotationSpec = internalApiOptIn)
            .addType(typeSpec = type)
            .build()
    }
}

internal fun annotationArray(values: List<String>): CodeBlock = CodeBlock
    .builder()
    .add(format = "[")
    .apply {
        values.forEachIndexed { index, value ->
            add(
                format = if (index == 0) "%S" else ", %S",
                value,
            )
        }
    }.add(format = "]")
    .build()
