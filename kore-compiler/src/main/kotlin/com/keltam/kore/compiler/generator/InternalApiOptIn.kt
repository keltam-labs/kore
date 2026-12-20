package com.keltam.kore.compiler.generator

import com.keltam.kore.compiler.KoreNames
import com.squareup.kotlinpoet.AnnotationSpec

/** Opt-in for files using Kore's internal code generation contracts. */
internal val internalApiOptIn: AnnotationSpec = AnnotationSpec
    .builder(type = KoreNames.OPT_IN)
    .useSiteTarget(useSiteTarget = AnnotationSpec.UseSiteTarget.FILE)
    .addMember(
        format = "%T::class",
        KoreNames.KORE_INTERNAL_API,
    ).build()
