package com.keltam.kore.compiler.resolver

import com.google.devtools.ksp.processing.Resolver
import com.google.devtools.ksp.symbol.KSAnnotated
import com.google.devtools.ksp.symbol.KSClassDeclaration
import com.google.devtools.ksp.symbol.KSPropertyDeclaration
import kotlinx.serialization.json.JsonPrimitive

internal fun KSAnnotated.description(): String =
    (findAnnotation("com.keltam.kore.Description")?.argument("value") as? String).orEmpty()

internal val integerTypes = setOf("kotlin.Byte", "kotlin.Short", "kotlin.Int", "kotlin.Long")
internal val decimalTypes = setOf("kotlin.Float", "kotlin.Double")
internal val arrayTypes = setOf(
    "kotlin.collections.List",
    "kotlin.collections.MutableList",
    "kotlin.collections.Set",
    "kotlin.collections.MutableSet",
)

// Char.isWhitespace(): categorías Zs, Zl y Zp, más U+0009–U+000D y U+001C–U+001F.
private const val WHITESPACE = "\\u0009-\\u000D\\u001C-\\u0020\\u00A0\\u1680" +
    "\\u2000-\\u200A\\u2028\\u2029\\u202F\\u205F\\u3000"
private const val NOT_BLANK_PATTERN = "[^$WHITESPACE]"
private val restrictionNames = listOf("Min", "Max", "DecimalMin", "DecimalMax", "Length", "Size", "Pattern", "NotBlank")

internal data class IntentRule(
    val keyword: String,
    val value: JsonPrimitive,
    val message: String,
    val runtimePattern: String? = null,
)

internal class IntentConstraints(
    private val logger: TrackingLogger,
    resolver: Resolver,
) {
    private val sourceClasses by lazy { resolver.sourceClasses().toList() }
    private val warnedOpenTypes = mutableSetOf<String>()

    fun warnOpenPolymorphism(declaration: KSClassDeclaration) {
        val name = declaration.qualifiedName?.asString() ?: return
        if (!warnedOpenTypes.add(name)) {
            return
        }
        val constrained = sourceClasses.firstOrNull { candidate ->
            candidate != declaration && candidate.isOrExtends(name) &&
                candidate.getAllProperties().any { it.hasConstraints() }
        } ?: return
        logger.warn(
            "[Kore] El polimorfismo abierto de $name no valida las restricciones de ${constrained.displayName()}",
            declaration,
        )
    }

    private val resolved = mutableMapOf<KSPropertyDeclaration, List<IntentRule>>()

    fun validateLocal(resolver: Resolver) {
        restrictionNames
            .asSequence()
            .flatMap { resolver.getSymbolsWithAnnotation("com.keltam.kore.$it") }
            .filterIsInstance<KSPropertyDeclaration>()
            .toList()
            .preferActualDeclarations()
            .forEach { rules(it) }
    }

    fun rules(property: KSPropertyDeclaration): List<IntentRule> =
        resolved.getOrPut(property) { constraints(property, logger) }
}

private fun KSPropertyDeclaration.hasConstraints(): Boolean =
    restrictionNames.any { findAnnotation("com.keltam.kore.$it") != null }

private fun constraints(
    property: KSPropertyDeclaration,
    logger: TrackingLogger,
): List<IntentRule> = buildList {
    val type = property.type.resolve()

    fun error(message: String) = logger.error("${property.simpleName.asString()}: $message", property)
    if (type.isError) {
        if (property.hasConstraints()) {
            error("no se puede resolver el tipo del campo con restricciones")
        }
        return@buildList
    }
    val name = type.declaration.expandedDeclaration().displayName()

    fun annotation(
        shortName: String,
        types: Set<String>,
        expected: String,
    ) = property.findAnnotation("com.keltam.kore.$shortName")?.takeIf {
        (name in types).also { valid ->
            if (!valid) {
                error("@$shortName requiere $expected")
            }
        }
    }

    val min = annotation("Min", integerTypes, "un entero con signo")?.argument("value") as? Long
    val max = annotation("Max", integerTypes, "un entero con signo")?.argument("value") as? Long
    if (min != null && max != null && min > max) {
        error("@Min debe ser menor o igual que @Max")
    }
    min?.let { add(IntentRule("minimum", JsonPrimitive(it), "Debe ser mayor o igual que $it")) }
    max?.let { add(IntentRule("maximum", JsonPrimitive(it), "Debe ser menor o igual que $it")) }

    fun decimal(shortName: String): Double? {
        val value = annotation(shortName, decimalTypes, "un Float o Double")?.argument("value") as? Double
        return value?.takeIf {
            it.isFinite().also {
                finite ->
                if (!finite) {
                    error("@$shortName requiere un límite finito")
                }
            }
        }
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
        if (lower < 0 || minimum > upper) {
            error("@$shortName requiere límites no negativos y min ≤ max")
        }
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
        if (none { it.keyword == "maxLength" }) {
            error("@Pattern requiere @Length(max = …) en el mismo campo; por ejemplo, @Length(max = 100)")
        }
        val portable = portablePattern(pattern)
        if (portable?.risky == true) {
            error(
                "@Pattern contiene una regex con riesgo de backtracking catastrófico: " +
                    "grupo cuantificado con cuantificadores internos o alternativas que pueden solaparse",
            )
        } else if (portable == null) {
            error("@Pattern contiene una regex inválida o fuera del subconjunto común de Kotlin Regex y ECMA-262")
        } else {
            add(
                IntentRule(
                    "pattern",
                    JsonPrimitive(portable.regex),
                    "Debe contener una coincidencia con $pattern",
                    portable.regex,
                ),
            )
        }
    }
    if (notBlank) {
        add(
            IntentRule(
                "notBlank",
                JsonPrimitive(NOT_BLANK_PATTERN),
                "Debe contener un carácter que no sea un espacio",
                NOT_BLANK_PATTERN,
            ),
        )
    }
}

private data class PortablePattern(
    val regex: String,
    val risky: Boolean,
)

private class PatternGroup(
    var branchStart: Int,
) {
    var hasQuantifier = false
    var hasOverlappingAlternatives = false
    private val prefixes = mutableListOf<String>()

    fun endAlternative(
        pattern: String,
        end: Int,
    ) {
        prefixes += pattern.substring(branchStart, end).takeWhile { it !in "\\.^$|?*+()[]{}" }
        branchStart = end + 1
    }

    // Compara los prefijos literales. Un prefijo vacío (p. ej. una clase o un escape inicial)
    // se considera ambiguo, igual que un prefijo que puede iniciar otra alternativa.
    fun finish(
        pattern: String,
        end: Int,
    ) {
        if (prefixes.isEmpty()) {
            return
        }
        endAlternative(pattern, end)
        hasOverlappingAlternatives = hasOverlappingAlternatives ||
            prefixes.sorted().zipWithNext().any { (first, second) -> second.startsWith(first) }
    }
}

// Valida la sintaxis y explicita las clases y anclas cuyo significado varía entre motores.
private fun portablePattern(pattern: String): PortablePattern? {
    val portable = StringBuilder()
    var index = 0
    var inClass = false
    var canQuantify = false
    var quantified = false
    val groups = mutableListOf<PatternGroup>()
    var closedGroup: PatternGroup? = null
    var risky = false
    while (index < pattern.length) {
        val char = pattern[index++]
        val previousGroup = closedGroup
        closedGroup = null
        when {
            char == '\\' -> {
                val escape = pattern.getOrNull(index++) ?: return null
                when (escape) {
                    'u' -> {
                        val digits = pattern.drop(index).take(4)
                        if (digits.length != 4 || digits.any { it !in "0123456789abcdefABCDEF" }) {
                            return null
                        }
                        index += 4
                        portable.append("\\u").append(digits)
                    }
                    in "dDwWsS" -> {
                        val range = when (escape.lowercaseChar()) {
                            'd' -> "0-9"
                            'w' -> "A-Za-z0-9_"
                            else -> WHITESPACE
                        }
                        // En una clase se usan rangos explícitos, evitando escapes ambiguos junto a un guion.
                        if (inClass) {
                            return null
                        }
                        portable.append(if (escape.isUpperCase()) "[^$range]" else "[$range]")
                    }
                    'v' -> portable.append("\\u000B")
                    '-' -> if (inClass) {
                        portable.append("\\-")
                    } else {
                        return null
                    }
                    in "fnrt", in "\\.^$|?*+()[]{}" -> portable.append('\\').append(escape)
                    else -> return null
                }
                canQuantify = true
                quantified = false
            }
            inClass -> {
                when (char) {
                    '[' -> return null
                    '&' -> if (pattern.getOrNull(index) == '&') {
                        return null
                    }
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
                    if (pattern.getOrNull(index + 1) != ':') {
                        return null
                    }
                    portable.append("?:")
                    index += 2
                }
                groups.add(PatternGroup(index))
                canQuantify = false
                quantified = false
            }
            char == ')' -> {
                if (groups.isEmpty()) {
                    return null
                }
                val group = groups.removeAt(groups.lastIndex)
                group.finish(pattern, index - 1)
                groups.lastOrNull()?.let { parent ->
                    parent.hasQuantifier = parent.hasQuantifier || group.hasQuantifier
                    parent.hasOverlappingAlternatives =
                        parent.hasOverlappingAlternatives || group.hasOverlappingAlternatives
                }
                closedGroup = group
                portable.append(char)
                canQuantify = true
                quantified = false
            }
            char in "^$|" -> {
                if (char == '|') {
                    groups.lastOrNull()?.endAlternative(pattern, index - 1)
                }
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
                if (!canQuantify || quantified) {
                    return null
                }
                var unbounded = char in "*+"
                groups.lastOrNull()?.hasQuantifier = true
                if (char == '{') {
                    val end = pattern.indexOf('}', index)
                    if (end < 0 || !Regex("[0-9]+(,[0-9]*)?").matches(pattern.substring(index, end))) {
                        return null
                    }
                    unbounded = pattern[end - 1] == ','
                    portable.append(pattern, index, end + 1)
                    index = end + 1
                }
                if (unbounded &&
                    (previousGroup?.hasQuantifier == true || previousGroup?.hasOverlappingAlternatives == true)
                ) {
                    risky = true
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
    if (inClass || groups.isNotEmpty() || runCatching { Regex(result) }.isFailure) {
        return null
    }
    return PortablePattern(result, risky)
}
