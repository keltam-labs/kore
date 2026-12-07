package com.gucodero.kore.compiler.resolver

import com.google.devtools.ksp.processing.Resolver
import com.google.devtools.ksp.symbol.KSAnnotated
import com.google.devtools.ksp.symbol.KSPropertyDeclaration
import kotlinx.serialization.json.JsonPrimitive

internal fun KSAnnotated.description(): String =
    (findAnnotation("com.gucodero.kore.Description")?.argument("value") as? String).orEmpty()

internal val integerTypes = setOf("kotlin.Byte", "kotlin.Short", "kotlin.Int", "kotlin.Long")
internal val decimalTypes = setOf("kotlin.Float", "kotlin.Double")
internal val arrayTypes = setOf(
    "kotlin.collections.List", "kotlin.collections.MutableList", "kotlin.collections.Set", "kotlin.collections.MutableSet",
)

// La misma clase literal se publica en el esquema y se usa en el Regex generado.
internal const val NOT_BLANK_PATTERN =
    "[^\\u0009-\\u000D\\u0020\\u0085\\u00A0\\u1680\\u2000-\\u200A\\u2028\\u2029\\u202F\\u205F\\u3000]"

internal data class IntentRule(
    val keyword: String,
    val value: JsonPrimitive,
    val message: String,
    val runtimePattern: String? = null,
)

internal class IntentConstraints(private val logger: TrackingLogger) {
    private val resolved = mutableMapOf<KSPropertyDeclaration, List<IntentRule>>()

    fun validateLocal(resolver: Resolver) {
        listOf("Min", "Max", "DecimalMin", "DecimalMax", "Length", "Size", "Pattern", "NotBlank")
            .asSequence()
            .flatMap { resolver.getSymbolsWithAnnotation("com.gucodero.kore.$it") }
            .filterIsInstance<KSPropertyDeclaration>()
            .toList()
            .preferActualDeclarations()
            .forEach { rules(it) }
    }

    fun rules(property: KSPropertyDeclaration): List<IntentRule> =
        resolved.getOrPut(property) { constraints(property, logger) }
}

private fun constraints(property: KSPropertyDeclaration, logger: TrackingLogger): List<IntentRule> = buildList {
    val type = property.type.resolve()
    if (type.isError) return@buildList
    val name = type.declaration.expandedDeclaration().displayName()

    fun error(message: String) = logger.error("${property.simpleName.asString()}: $message", property)
    fun annotation(shortName: String, types: Set<String>, expected: String) =
        property.findAnnotation("com.gucodero.kore.$shortName")?.takeIf {
            (name in types).also { valid -> if (!valid) error("@$shortName requiere $expected") }
        }

    val min = annotation("Min", integerTypes, "un entero con signo")?.argument("value") as? Long
    val max = annotation("Max", integerTypes, "un entero con signo")?.argument("value") as? Long
    if (min != null && max != null && min > max) error("@Min debe ser menor o igual que @Max")
    min?.let { add(IntentRule("minimum", JsonPrimitive(it), "Debe ser mayor o igual que $it")) }
    max?.let { add(IntentRule("maximum", JsonPrimitive(it), "Debe ser menor o igual que $it")) }

    fun decimal(shortName: String): Double? {
        val value = annotation(shortName, decimalTypes, "un Float o Double")?.argument("value") as? Double
        return value?.takeIf { it.isFinite().also { finite -> if (!finite) error("@$shortName requiere un límite finito") } }
    }

    val decimalMin = decimal("DecimalMin")
    val decimalMax = decimal("DecimalMax")
    if (decimalMin != null && decimalMax != null && decimalMin > decimalMax) {
        error("@DecimalMin debe ser menor o igual que @DecimalMax")
    }
    decimalMin?.let { add(IntentRule("minimum", JsonPrimitive(it), "Debe ser mayor o igual que $it")) }
    decimalMax?.let { add(IntentRule("maximum", JsonPrimitive(it), "Debe ser menor o igual que $it")) }

    val strings = setOf("kotlin.String")
    val notBlank = annotation("NotBlank", strings, "un String") != null
    fun countLimits(
        shortName: String,
        types: Set<String>,
        expected: String,
        suffix: String,
        singular: String,
        plural: String,
        floor: Int,
    ) {
        val bounds = annotation(shortName, types, expected)
        val lower = (bounds?.argument("min") as? Int) ?: 0
        val upper = (bounds?.argument("max") as? Int) ?: Int.MAX_VALUE
        val minimum = maxOf(lower, floor)
        if (lower < 0 || minimum > upper) error("@$shortName requiere límites no negativos y min ≤ max")
        if (minimum > 0) {
            val noun = if (minimum == 1) singular else plural
            add(IntentRule("min$suffix", JsonPrimitive(minimum), "Debe tener al menos $minimum $noun"))
        }
        if (upper < Int.MAX_VALUE) {
            val noun = if (upper == 1) singular else plural
            add(IntentRule("max$suffix", JsonPrimitive(upper), "Debe tener como máximo $upper $noun"))
        }
    }
    countLimits("Length", strings, "un String", "Length", "carácter", "caracteres", if (notBlank) 1 else 0)
    countLimits("Size", arrayTypes, "una lista o set", "Items", "elemento", "elementos", 0)

    val pattern = annotation("Pattern", strings, "un String")?.argument("regex") as? String
    if (pattern != null) {
        val portable = portablePattern(pattern)
        if (portable == null) {
            error("@Pattern contiene una regex inválida o fuera del subconjunto común de Kotlin Regex y ECMA-262")
        } else {
            add(IntentRule("pattern", JsonPrimitive(pattern), "Debe contener una coincidencia con $pattern", portable))
        }
    }
    if (notBlank) {
        add(IntentRule("notBlank", JsonPrimitive(NOT_BLANK_PATTERN),
            "Debe contener un carácter que no sea un espacio", NOT_BLANK_PATTERN))
    }
}

// Valida la sintaxis y explicita las clases y anclas cuyo significado varía entre motores.
private fun portablePattern(pattern: String): String? {
    val portable = StringBuilder()
    var index = 0
    var inClass = false
    var canQuantify = false
    var quantified = false
    while (index < pattern.length) {
        val char = pattern[index++]
        when {
            char == '\\' -> {
                val escape = pattern.getOrNull(index++) ?: return null
                when (escape) {
                    'u' -> {
                        val digits = pattern.drop(index).take(4)
                        if (digits.length != 4 || digits.any { it !in "0123456789abcdefABCDEF" }) return null
                        index += 4
                        portable.append("\\u").append(digits)
                    }
                    in "dDwWsS" -> {
                        val range = when (escape.lowercaseChar()) {
                            'd' -> "0-9"
                            'w' -> "A-Za-z0-9_"
                            else -> "\\u0009-\\u000D\\u0020\\u00A0\\u1680\\u2000-\\u200A\\u2028\\u2029\\u202F\\u205F\\u3000\\uFEFF"
                        }
                        // En una clase se usan rangos explícitos, evitando escapes ambiguos junto a un guion.
                        if (inClass) return null
                        portable.append(if (escape.isUpperCase()) "[^$range]" else "[$range]")
                    }
                    'v' -> portable.append("\\u000B")
                    '-' -> if (inClass) portable.append("\\-") else return null
                    in "fnrt", in "\\.^$|?*+()[]{}" -> portable.append('\\').append(escape)
                    else -> return null
                }
                canQuantify = true
                quantified = false
            }
            inClass -> {
                when (char) {
                    '[' -> return null
                    '&' -> if (pattern.getOrNull(index) == '&') return null
                    ']' -> {
                        inClass = false
                        canQuantify = true
                        quantified = false
                    }
                }
                portable.append(char)
            }
            char == '[' -> {
                portable.append(char)
                inClass = true
            }
            char == '(' -> {
                portable.append(char)
                if (pattern.getOrNull(index) == '?') {
                    if (pattern.getOrNull(index + 1) != ':') return null
                    portable.append("?:")
                    index += 2
                }
                canQuantify = false
                quantified = false
            }
            char in "^$|" -> {
                portable.append(if (char == '$') "(?![\\s\\S])" else char.toString())
                canQuantify = false
                quantified = false
            }
            char in "*+?{" -> {
                portable.append(char)
                if (quantified && char == '?') {
                    quantified = false
                    canQuantify = false
                    continue
                }
                if (!canQuantify || quantified) return null
                if (char == '{') {
                    val end = pattern.indexOf('}', index)
                    if (end < 0 || !Regex("[0-9]+(,[0-9]*)?").matches(pattern.substring(index, end))) return null
                    portable.append(pattern, index, end + 1)
                    index = end + 1
                }
                quantified = true
            }
            char in "]}" -> return null
            else -> {
                portable.append(if (char == '.') "[^\\r\\n\\u2028\\u2029]" else char.toString())
                canQuantify = true
                quantified = false
            }
        }
    }
    val result = portable.toString()
    return result.takeIf { !inClass && runCatching { Regex(it) }.isSuccess }
}
