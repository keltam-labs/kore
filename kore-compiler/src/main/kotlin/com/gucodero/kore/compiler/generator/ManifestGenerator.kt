package com.gucodero.kore.compiler.generator

import com.gucodero.kore.compiler.KoreNames
import com.gucodero.kore.compiler.model.KoreManifestSpec
import com.squareup.kotlinpoet.AnnotationSpec
import com.squareup.kotlinpoet.CodeBlock
import com.squareup.kotlinpoet.FileSpec
import com.squareup.kotlinpoet.TypeSpec

/**
 * Genera, junto al `@KoreModule`, la clase que lleva su manifiesto:
 *
 * ```kotlin
 * @KoreManifest
 * @KtorfitManifest(provided = [], requiredBy = ["app.notes.NotesApi"], required = [""])  // si usa kore-ktorfit
 * public class NotesKoreManifest
 * ```
 *
 * La app la busca por su nombre (`<Entrada>Manifest`) y la lee del classpath: si está, el módulo Gradle de la feature
 * es una dependencia y corre Kore; si lleva `@KtorfitManifest`, la app valida sus instancias de Ktorfit con las demás.
 */
internal object ManifestGenerator {

    fun generate(manifest: KoreManifestSpec): FileSpec {
        val type = TypeSpec.classBuilder(manifest.manifestClass)
            .addKdoc("Generado por Kore: el manifiesto de [%T], que lee el `@Kore` de la app.", manifest.module)
            .addAnnotation(KoreNames.KORE_MANIFEST_CLASS)
            .apply {
                if (manifest.httpClients.isNotEmpty() || manifest.remoteClients.isNotEmpty()) {
                    addAnnotation(
                        AnnotationSpec.builder(KoreNames.HTTP_CLIENT_MANIFEST)
                            .addMember("provided = %L", annotationArray(manifest.httpClients.map { it.orEmpty() }))
                            .apply {
                                if (manifest.remoteClients.isNotEmpty()) {
                                    addMember("required = %L", annotationArray(manifest.remoteClients.map { it.client.orEmpty() }))
                                    addMember("requiredBy = %L", annotationArray(manifest.remoteClients.map { it.contract }))
                                }
                            }
                            .build()
                    )
                }
                manifest.ktorfit?.let { ktorfit ->
                    addAnnotation(
                        AnnotationSpec.builder(KoreNames.KTORFIT_MANIFEST_CLASS)
                            .addMember("provided = %L", annotationArray(ktorfit.provided.map { it.orEmpty() }))
                            .addMember("requiredBy = %L", annotationArray(ktorfit.required.map { it.api }))
                            .addMember("required = %L", annotationArray(ktorfit.required.map { it.name.orEmpty() }))
                            .build()
                    )
                }
            }
            .build()
        return FileSpec.builder(manifest.manifestClass)
            .addFileComment(GENERATED_FILE_COMMENT)
            .apply {
                if (manifest.httpClients.isNotEmpty() || manifest.remoteClients.isNotEmpty()) {
                    addAnnotation(
                        AnnotationSpec.builder(KoreNames.OPT_IN)
                            .useSiteTarget(AnnotationSpec.UseSiteTarget.FILE)
                            .addMember("%T::class", KoreNames.KORE_INTERNAL_API)
                            .build()
                    )
                }
            }
            .addType(type)
            .build()
    }
}

internal fun annotationArray(values: List<String>): CodeBlock =
    CodeBlock.builder()
        .add("[")
        .apply { values.forEachIndexed { index, value -> add(if (index == 0) "%S" else ", %S", value) } }
        .add("]")
        .build()
