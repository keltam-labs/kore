package com.keltam.kore.compiler.generator

import com.keltam.kore.compiler.KoreNames
import com.squareup.kotlinpoet.AnnotationSpec

/** Opt-in de los archivos que usan los contratos internos de generación de Kore. */
internal val internalApiOptIn: AnnotationSpec = AnnotationSpec
    .builder(type = KoreNames.OPT_IN)
    .useSiteTarget(useSiteTarget = AnnotationSpec.UseSiteTarget.FILE)
    .addMember(
        format = "%T::class",
        KoreNames.KORE_INTERNAL_API,
    ).build()
