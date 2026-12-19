package com.keltam.kore.compiler.resolver

import com.google.devtools.ksp.processing.Resolver
import com.google.devtools.ksp.symbol.KSAnnotated
import com.google.devtools.ksp.symbol.KSClassDeclaration
import com.google.devtools.ksp.symbol.KSPropertyDeclaration
import kotlinx.serialization.json.JsonPrimitive

internal fun KSAnnotated.description(): String =
    (findAnnotation(fqn = "com.keltam.kore.Description")?.argument(name = "value") as? String).orEmpty()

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
        if (!warnedOpenTypes.add(element = name)) {
            return
        }
        val constrained = sourceClasses.firstOrNull { candidate ->
            candidate != declaration && candidate.isOrExtends(qualifiedName = name) &&
                candidate.getAllProperties().any { it.hasConstraints() }
        } ?: return
        logger.warn(
            message = "[Kore] El polimorfismo abierto de $name no valida " +
                "las restricciones de ${constrained.displayName()}",
            symbol = declaration,
        )
    }

    private val resolved = mutableMapOf<KSPropertyDeclaration, List<IntentRule>>()

    fun validateLocal(resolver: Resolver) {
        restrictionNames
            .asSequence()
            .flatMap { resolver.getSymbolsWithAnnotation(annotationName = "com.keltam.kore.$it") }
            .filterIsInstance<KSPropertyDeclaration>()
            .toList()
            .preferActualDeclarations()
            .forEach { rules(property = it) }
    }

    fun rules(property: KSPropertyDeclaration): List<IntentRule> = resolved.getOrPut(key = property) {
        constraints(
            property = property,
            logger = logger,
        )
    }
}

private fun KSPropertyDeclaration.hasConstraints(): Boolean =
    restrictionNames.any { findAnnotation(fqn = "com.keltam.kore.$it") != null }

private fun constraints(
    property: KSPropertyDeclaration,
    logger: TrackingLogger,
): List<IntentRule> = buildList {
    val type = property.type.resolve()

    fun error(message: String) = logger.error(
        message = "${property.simpleName.asString()}: $message",
        symbol = property,
    )
    if (type.isError) {
        if (property.hasConstraints()) {
            error(message = "no se puede resolver el tipo del campo con restricciones")
        }
        return@buildList
    }
    val name = type.declaration.expandedDeclaration().displayName()

    fun annotation(
        shortName: String,
        types: Set<String>,
        expected: String,
    ) = property.findAnnotation(fqn = "com.keltam.kore.$shortName")?.takeIf {
        (name in types).also { valid ->
            if (!valid) {
                error(message = "@$shortName requiere $expected")
            }
        }
    }

    val min = annotation(
        shortName = "Min",
        types = integerTypes,
        expected = "un entero con signo",
    )?.argument(name = "value") as? Long
    val max = annotation(
        shortName = "Max",
        types = integerTypes,
        expected = "un entero con signo",
    )?.argument(name = "value") as? Long
    if (min != null && max != null && min > max) {
        error(message = "@Min debe ser menor o igual que @Max")
    }
    min?.let {
        add(
            element = IntentRule(
                keyword = "minimum",
                value = JsonPrimitive(value = it),
                message = "Debe ser mayor o igual que $it",
            ),
        )
    }
    max?.let {
        add(
            element = IntentRule(
                keyword = "maximum",
                value = JsonPrimitive(value = it),
                message = "Debe ser menor o igual que $it",
            ),
        )
    }

    fun decimal(shortName: String): Double? {
        val value = annotation(
            shortName = shortName,
            types = decimalTypes,
            expected = "un Float o Double",
        )?.argument(name = "value") as? Double
        return value?.takeIf {
            it.isFinite().also {
                finite ->
                if (!finite) {
                    error(message = "@$shortName requiere un límite finito")
                }
            }
        }
    }

    val decimalMin = decimal(shortName = "DecimalMin")
    val decimalMax = decimal(shortName = "DecimalMax")
    if (decimalMin != null && decimalMax != null && decimalMin > decimalMax) {
        error(message = "@DecimalMin debe ser menor o igual que @DecimalMax")
    }
    decimalMin?.let {
        add(
            element = IntentRule(
                keyword = "minimum",
                value = JsonPrimitive(value = it),
                message = "Debe ser mayor o igual que $it",
            ),
        )
    }
    decimalMax?.let {
        add(
            element = IntentRule(
                keyword = "maximum",
                value = JsonPrimitive(value = it),
                message = "Debe ser menor o igual que $it",
            ),
        )
    }

    val strings = setOf(element = "kotlin.String")
    val notBlank = annotation(
        shortName = "NotBlank",
        types = strings,
        expected = "un String",
    ) != null

    fun countLimits(
        shortName: String,
        types: Set<String>,
        expected: String,
        suffix: String,
        singular: String,
        plural: String,
        floor: Int,
    ) {
        val bounds = annotation(
            shortName = shortName,
            types = types,
            expected = expected,
        )
        val lower = (bounds?.argument(name = "min") as? Int) ?: 0
        val upper = (bounds?.argument(name = "max") as? Int) ?: Int.MAX_VALUE
        val minimum = maxOf(
            a = lower,
            b = floor,
        )
        if (lower < 0 || minimum > upper) {
            error(message = "@$shortName requiere límites no negativos y min ≤ max")
        }
        if (minimum > 0) {
            val noun = if (minimum == 1) singular else plural
            add(
                element = IntentRule(
                    keyword = "min$suffix",
                    value = JsonPrimitive(value = minimum),
                    message = "Debe tener al menos $minimum $noun",
                ),
            )
        }
        if (upper < Int.MAX_VALUE) {
            val noun = if (upper == 1) singular else plural
            add(
                element = IntentRule(
                    keyword = "max$suffix",
                    value = JsonPrimitive(value = upper),
                    message = "Debe tener como máximo $upper $noun",
                ),
            )
        }
    }
    countLimits(
        shortName = "Length",
        types = strings,
        expected = "un String",
        suffix = "Length",
        singular = "carácter",
        plural = "caracteres",
        floor = if (notBlank) 1 else 0,
    )
    countLimits(
        shortName = "Size",
        types = arrayTypes,
        expected = "una lista o set",
        suffix = "Items",
        singular = "elemento",
        plural = "elementos",
        floor = 0,
    )

    val pattern = annotation(
        shortName = "Pattern",
        types = strings,
        expected = "un String",
    )?.argument(name = "regex") as? String
    if (pattern != null) {
        if (none { it.keyword == "maxLength" }) {
            error(message = "@Pattern requiere @Length(max = …) en el mismo campo; por ejemplo, @Length(max = 100)")
        }
        val portable = portablePattern(pattern = pattern)
        if (portable?.risky == true) {
            error(
                message = "@Pattern contiene una regex con riesgo de backtracking catastrófico: " +
                    "grupo cuantificado con cuantificadores internos o alternativas que pueden solaparse",
            )
        } else if (portable == null) {
            error(
                message = "@Pattern contiene una regex inválida o fuera " +
                    "del subconjunto común de Kotlin Regex y ECMA-262",
            )
        } else {
            add(
                element = IntentRule(
                    keyword = "pattern",
                    value = JsonPrimitive(value = portable.regex),
                    message = "Debe contener una coincidencia con $pattern",
                    runtimePattern = portable.regex,
                ),
            )
        }
    }
    if (notBlank) {
        add(
            element = IntentRule(
                keyword = "notBlank",
                value = JsonPrimitive(value = NOT_BLANK_PATTERN),
                message = "Debe contener un carácter que no sea un espacio",
                runtimePattern = NOT_BLANK_PATTERN,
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
        prefixes += pattern
            .substring(
                startIndex = branchStart,
                endIndex = end,
            ).takeWhile { it !in "\\.^$|?*+()[]{}" }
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
        endAlternative(
            pattern = pattern,
            end = end,
        )
        hasOverlappingAlternatives = hasOverlappingAlternatives ||
            prefixes.sorted().zipWithNext().any { (first, second) -> second.startsWith(prefix = first) }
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
                val escape = pattern.getOrNull(index = index++) ?: return null
                when (escape) {
                    'u' -> {
                        val digits = pattern.drop(n = index).take(n = 4)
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
                    '&' -> if (pattern.getOrNull(index = index) == '&') {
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
                if (pattern.getOrNull(index = index) == '?') {
                    if (pattern.getOrNull(index = index + 1) != ':') {
                        return null
                    }
                    portable.append("?:")
                    index += 2
                }
                groups.add(element = PatternGroup(branchStart = index))
                canQuantify = false
                quantified = false
            }
            char == ')' -> {
                if (groups.isEmpty()) {
                    return null
                }
                val group = groups.removeAt(index = groups.lastIndex)
                group.finish(
                    pattern = pattern,
                    end = index - 1,
                )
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
                    groups.lastOrNull()?.endAlternative(
                        pattern = pattern,
                        end = index - 1,
                    )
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
                    val end = pattern.indexOf(
                        char = '}',
                        startIndex = index,
                    )
                    if (end < 0 ||
                        !Regex(
                            pattern = "[0-9]+(,[0-9]*)?",
                        ).matches(
                            input = pattern.substring(
                                startIndex = index,
                                endIndex = end,
                            ),
                        )
                    ) {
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
    if (inClass || groups.isNotEmpty() || runCatching { Regex(pattern = result) }.isFailure) {
        return null
    }
    return PortablePattern(
        regex = result,
        risky = risky,
    )
}
