package com.keltam.kore.compiler.resolver

import com.google.devtools.ksp.processing.Resolver
import com.google.devtools.ksp.symbol.KSDeclaration
import com.google.devtools.ksp.symbol.KSFile
import com.google.devtools.ksp.symbol.KSPropertyDeclaration
import com.google.devtools.ksp.symbol.KSTypeAlias

internal class DesignSourceRules(
    source: String,
    file: KSFile,
    resolver: Resolver,
    moduleNames: Map<String, List<KSDeclaration>>,
    annotatedDeclarations: List<KSDeclaration>,
    private val report: (Int, String, Boolean) -> Unit,
) {
    private val syntax = DesignSyntax(source = source)
    private val names = DesignNames(
        syntax = syntax,
        file = file,
        resolver = resolver,
        moduleNames = moduleNames,
    )
    private val scopes =
        DesignScopes(
            syntax = syntax,
            file = file,
            annotatedDeclarations = annotatedDeclarations,
            report = report,
        )

    fun validate() {
        for (index in syntax.indices) {
            if (!syntax.isName(index = index) || index in names.directives || scopes.excludes(index = index)) {
                continue
            }
            if (syntax[index + 1] in setOf("=", ":") || scopes.isLambdaParameter(index = index)) {
                continue
            }
            val call = syntax.isCall(index = index)
            checkReference(
                index = index,
                call = call,
            )
            if (call) {
                checkCall(index = index)
            }
        }
    }

    private fun checkReference(
        index: Int,
        call: Boolean,
    ) {
        if (call) {
            return
        }
        val member = syntax[index]
        if (member !in materialRoles && member !in namedColors &&
            (syntax.receiver(selector = index) != null || !names.isExplicitImport(name = member))
        ) {
            return
        }
        val matches = candidates(index = index)
        val materialMember = matches.firstOrNull { it in materialMembers }?.substringAfterLast(delimiter = '.')
        if (materialMember != null) {
            emitMaterial(
                index = index,
                member = materialMember,
                ambiguous = matches.size > 1,
            )
        } else if (syntax.receiver(selector = index) == null && matches.isEmpty() && member in materialRoles) {
            materialReceiver(index = index)?.let {
                emitMaterial(
                    index = index,
                    member = member,
                    ambiguous = it,
                )
            }
        }
        val namedColor = matches.firstOrNull { it in composeColors }
        if (namedColor != null) {
            emit(
                index = index,
                message = "Color.${namedColor.substringAfterLast(
                    delimiter = '.',
                )} fija un color. Usa un color por rol de <Prefijo>Theme.colors.",
                ambiguous = matches.size > 1,
            )
        }
    }

    private fun materialReceiver(index: Int): Boolean? {
        for (scope in syntax.scopes(index = index)) {
            if (syntax[scope] != "{") {
                continue
            }
            val end = scope - 1
            val open = syntax.pair(index = end)
            if (syntax[end] != ")" || open < 0 || syntax[open - 1] != "with") {
                continue
            }
            val receiver = syntax.arguments(open = open).singleOrNull()?.expression ?: return null
            val path = syntax.path(range = receiver) ?: return null
            val matches = resolve(
                path = path,
                at = receiver.first,
            )
            if (matches.none { it in materialThemes }) {
                return null
            }
            val localWith = scopes.binding(
                name = "with",
                at = open - 1,
            ) != null ||
                candidates(index = open - 1).any { it != "kotlin.with" }
            return matches.size > 1 || localWith
        }
        return null
    }

    private fun emitMaterial(
        index: Int,
        member: String,
        ambiguous: Boolean,
    ) {
        val role = materialRoles.getValue(key = member)
        emit(
            index = index,
            message = "La lectura directa de MaterialTheme.$member usa el tema de Material. " +
                "Lee $role del objeto del tema del design system.",
            ambiguous = ambiguous,
        )
    }

    private fun checkCall(index: Int) {
        if (syntax[index - 1] in setOf("fun", "class", "interface", "object", "@", "::")) {
            return
        }
        val arguments = syntax.arguments(open = index + 1)
        val typography = arguments.filter { it.name in typographyArguments }
        val alpha = arguments.firstOrNull { it.name == "alpha" && isNumber(range = it.expression) }
        val callee = syntax[index]
        if (callee == "copy") {
            val receiver = syntax.receiver(selector = index) ?: return
            if (typography.isEmpty() && alpha == null) {
                return
            }
            val kind = valueKind(range = receiver)
            if (kind in setOf(ValueKind.Typography, ValueKind.Unknown)) {
                typography.forEach {
                    emitTypography(
                        argument = it,
                        ambiguous = kind == ValueKind.Unknown,
                    )
                }
            }
            if (alpha != null && kind in setOf(ValueKind.Color, ValueKind.Unknown)) {
                emit(
                    index = alpha.start,
                    message = "copy(alpha = …) fija una transparencia. Usa un valor de Alpha con nombre.",
                    ambiguous = kind == ValueKind.Unknown,
                )
            }
            return
        }

        val matches = candidates(index = index)
        val ambiguous = matches.size > 1
        val shape = matches.firstOrNull { it in cornerShapes }
        when {
            COLOR in matches && concreteColor(arguments = arguments) ->
                emit(
                    index = index,
                    message = "Color(...) fija un color. Usa un color por rol de <Prefijo>Theme.colors.",
                    ambiguous = ambiguous,
                )
            "$FOUNDATION.isSystemInDarkTheme" in matches ->
                emit(
                    index = index,
                    message = "isSystemInDarkTheme() consulta el sistema. Lee <Prefijo>Theme.isDark.",
                    ambiguous = ambiguous,
                )
            shape != null -> checkShape(
                index = index,
                shape = shape,
                arguments = arguments,
                ambiguous = ambiguous,
            )
        }
        for (argument in typography) {
            val parameter = requireNotNull(value = argument.name)
            if (matches.any {
                    hasTypographyArgument(
                        name = it,
                        parameter = parameter,
                    )
                }
            ) {
                emitTypography(
                    argument = argument,
                    ambiguous = ambiguous,
                )
            }
        }
    }

    private fun checkShape(
        index: Int,
        shape: String,
        arguments: List<DesignArgument>,
        ambiguous: Boolean,
    ) {
        val kinds = arguments.map { valueKind(range = it.expression) }.filterNot { it == ValueKind.Shape }
        if (kinds.isEmpty()) {
            return
        }
        val unresolved = kinds.all { it == ValueKind.Unknown }
        emit(
            index = index,
            message = "${shape.substringAfterLast(
                delimiter = '.',
            )}(...) fija una medida. Usa una forma de <Prefijo>Theme.shapes.",
            ambiguous = ambiguous || unresolved,
        )
    }

    private fun hasTypographyArgument(
        name: String,
        parameter: String,
    ): Boolean {
        if (name in textStyles) {
            return true
        }
        val pkg = name.substringBeforeLast(delimiter = '.')
        if (pkg != MATERIAL && pkg != "${MATERIAL}3" && pkg != FOUNDATION &&
            !pkg.startsWith(prefix = "$FOUNDATION.")
        ) {
            return false
        }
        return name == "$FOUNDATION.text.BasicText" || name in materialText ||
            names.takesTypographyArgument(
                name = name,
                parameter = parameter,
            )
    }

    private fun emitTypography(
        argument: DesignArgument,
        ambiguous: Boolean,
    ) = emit(
        index = argument.start,
        message = "${argument.name} fija una propiedad tipográfica. Usa un rol de <Prefijo>Theme.typography.",
        ambiguous = ambiguous,
    )

    private fun candidates(index: Int): Set<String> {
        val receiver = syntax.receiver(selector = index)
        val path = if (receiver == null) {
            listOf(element = syntax[index])
        } else {
            syntax.path(range = receiver)?.plus(element = syntax[index]) ?: return emptySet()
        }
        return resolve(
            path = path,
            at = index,
        )
    }

    private fun resolve(
        path: List<String>,
        at: Int,
    ): Set<String> {
        val binding = scopes.binding(
            name = path.first(),
            at = at,
        ) ?: return names.candidates(path = path)
        val symbol = binding.symbol
        return if (symbol is KSTypeAlias || (symbol?.parentDeclaration == null && symbol?.qualifiedName != null)) {
            setOfNotNull(
                element = symbol.designName()?.let {
                    (
                        listOf(
                            element = it,
                        ) + path.drop(n = 1)
                    ).joinToString(separator = ".")
                },
            )
        } else {
            emptySet()
        }
    }

    private fun valueKind(
        range: IntRange,
        visited: Set<Int> = emptySet(),
    ): ValueKind {
        val expression = syntax.unwrap(range = range)
        if (expression.isEmpty() || expression.first in visited) {
            return ValueKind.Unknown
        }
        if (isNumber(range = expression) ||
            (syntax.isNumber(index = expression.first) && syntax.isDot(index = expression.first + 1))
        ) {
            return ValueKind.Other
        }
        val path = syntax.path(range = expression)
        if (path != null) {
            val matches = resolve(
                path = path,
                at = expression.first,
            )
            if (matches.isNotEmpty() && matches.all { it.startsWith(prefix = "$COLOR.") }) {
                return ValueKind.Color
            }
            val binding = scopes.binding(
                name = path.first(),
                at = expression.first,
            )
            if (path.size == 1 && binding != null) {
                val initializer = binding.initializer?.let {
                    valueKind(
                        range = it,
                        visited = visited + expression.first,
                    )
                }
                if (initializer == ValueKind.Shape) {
                    return initializer
                }
                val className = (binding.symbol as? KSPropertyDeclaration)
                    ?.type
                    ?.resolve()
                    ?.declaration
                    ?.designName()
                if (className != null) {
                    return kindOfType(name = className)
                }
                binding.type?.let { type ->
                    val resolved = syntax.path(range = type)?.let {
                        resolve(
                            path = it,
                            at = type.first,
                        ).singleOrNull()
                    }
                    if (resolved != null) {
                        return kindOfType(name = resolved)
                    }
                    if (scopes.binding(
                            name = syntax[type.first],
                            at = type.first,
                        ) != null
                    ) {
                        return ValueKind.Other
                    }
                    return ValueKind.Unknown
                }
                if (initializer != null) {
                    return initializer
                }
            }
            val roles = (matches + path.joinToString(separator = ".")).mapNotNull(transform = ::themeRole).toSet()
            if (roles.size == 1) {
                return roles.single()
            }
            if (matches.size == 1) {
                names.propertyType(name = matches.single())?.let { return kindOfType(name = it) }
            }
        }

        val open = syntax.pair(index = expression.last)
        if (syntax[expression.last] == ")" && open > expression.first && syntax.isName(index = open - 1)) {
            val callee = open - 1
            if (syntax[callee] == "copy") {
                val receiver = syntax.receiver(selector = callee) ?: return ValueKind.Unknown
                return valueKind(
                    range = receiver,
                    visited = visited + expression.first,
                )
            }
            val matches = candidates(index = callee)
            if (matches.size == 1) {
                return kindOfType(name = matches.single())
            }
            if (scopes.binding(
                    name = syntax[callee],
                    at = callee,
                ) != null
            ) {
                return ValueKind.Other
            }
        }
        return ValueKind.Unknown
    }

    private fun concreteColor(arguments: List<DesignArgument>): Boolean {
        val first = arguments.firstOrNull()?.expression?.let(block = syntax::unwrap)
        if (first != null && first.first == first.last && syntax.isNumber(index = first.first) &&
            syntax[first.first].startsWith(
                prefix = "0x",
                ignoreCase = true,
            )
        ) {
            return true
        }
        return listOf("red", "green", "blue").withIndex().all { (index, name) ->
            val argument =
                arguments.firstOrNull { it.name == name }
                    ?: arguments.getOrNull(index = index)?.takeIf { it.name == null }
            argument != null && isNumber(range = argument.expression)
        }
    }

    private fun isNumber(range: IntRange): Boolean {
        val expression = syntax.unwrap(range = range)
        if (expression.isEmpty()) {
            return false
        }
        val start = expression.first + if (syntax[expression.first] in setOf("+", "-")) 1 else 0
        return start == expression.last && syntax.isNumber(index = start)
    }

    private fun emit(
        index: Int,
        message: String,
        ambiguous: Boolean,
    ) = report(syntax.line(index = index), message, ambiguous)
}

private enum class ValueKind { Color, Typography, Shape, Other, Unknown }

private fun kindOfType(name: String): ValueKind = when (name) {
    COLOR -> ValueKind.Color
    TEXT_STYLE -> ValueKind.Typography
    else -> ValueKind.Other
}

private const val FOUNDATION = "androidx.compose.foundation"
private const val MATERIAL = "androidx.compose.material"
private const val COLOR = "androidx.compose.ui.graphics.Color"
private val materialRoles = mapOf(
    "colorScheme" to "los colores",
    "typography" to "la tipografía",
    "shapes" to "las formas",
)
private val materialThemes = setOf("$MATERIAL.MaterialTheme", "${MATERIAL}3.MaterialTheme")
private val materialMembers = materialThemes.flatMap { theme -> materialRoles.keys.map { "$theme.$it" } }.toSet()
private val namedColors =
    setOf("Black", "DarkGray", "Gray", "LightGray", "White", "Red", "Green", "Blue", "Yellow", "Cyan", "Magenta")
private val composeColors = namedColors.flatMap { listOf("$COLOR.$it", "$COLOR.Companion.$it") }.toSet()
private val typographyArguments = setOf("fontSize", "lineHeight", "fontFamily", "letterSpacing")
private val cornerShapes = setOf("$FOUNDATION.shape.RoundedCornerShape", "$FOUNDATION.shape.CutCornerShape")
private const val TEXT_STYLE = "androidx.compose.ui.text.TextStyle"
private val textStyles =
    setOf(TEXT_STYLE, "androidx.compose.ui.text.SpanStyle", "androidx.compose.ui.text.ParagraphStyle")
private val materialText = setOf("$MATERIAL.Text", "${MATERIAL}3.Text")

private fun themeRole(name: String): ValueKind? {
    val path = name.split('.')
    val root = path.indexOfFirst { it.endsWith(suffix = "Theme") }
    if (root < 0) {
        return null
    }
    return when (path.getOrNull(index = root + 1)) {
        "colors", "colorScheme" -> ValueKind.Color
        "typography" -> ValueKind.Typography
        "shapes" -> ValueKind.Shape
        else -> null
    }
}
