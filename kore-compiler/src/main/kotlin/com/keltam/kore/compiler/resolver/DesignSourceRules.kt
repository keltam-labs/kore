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
    private val syntax = DesignSyntax(source)
    private val names = DesignNames(syntax, file, resolver, moduleNames)
    private val scopes = DesignScopes(syntax, file, annotatedDeclarations, report)

    fun validate() {
        for (index in syntax.indices) {
            if (!syntax.isName(index) || index in names.directives || scopes.excludes(index)) {
                continue
            }
            if (syntax[index + 1] in setOf("=", ":") || scopes.isLambdaParameter(index)) {
                continue
            }
            val call = syntax.isCall(index)
            checkReference(index, call)
            if (call) {
                checkCall(index)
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
            (syntax.receiver(index) != null || !names.isExplicitImport(member))
        ) {
            return
        }
        val matches = candidates(index)
        val materialMember = matches.firstOrNull { it in materialMembers }?.substringAfterLast('.')
        if (materialMember != null) {
            emitMaterial(index, materialMember, matches.size > 1)
        } else if (syntax.receiver(index) == null && matches.isEmpty() && member in materialRoles) {
            materialReceiver(index)?.let { emitMaterial(index, member, it) }
        }
        val namedColor = matches.firstOrNull { it in composeColors }
        if (namedColor != null) {
            emit(
                index,
                "Color.${namedColor.substringAfterLast(
                    '.',
                )} fija un color. Usa un color por rol de <Prefijo>Theme.colors.",
                matches.size > 1,
            )
        }
    }

    private fun materialReceiver(index: Int): Boolean? {
        for (scope in syntax.scopes(index)) {
            if (syntax[scope] != "{") {
                continue
            }
            val end = scope - 1
            val open = syntax.pair(end)
            if (syntax[end] != ")" || open < 0 || syntax[open - 1] != "with") {
                continue
            }
            val receiver = syntax.arguments(open).singleOrNull()?.expression ?: return null
            val path = syntax.path(receiver) ?: return null
            val matches = resolve(path, receiver.first)
            if (matches.none { it in materialThemes }) {
                return null
            }
            val localWith = scopes.binding("with", open - 1) != null ||
                candidates(open - 1).any { it != "kotlin.with" }
            return matches.size > 1 || localWith
        }
        return null
    }

    private fun emitMaterial(
        index: Int,
        member: String,
        ambiguous: Boolean,
    ) {
        val role = materialRoles.getValue(member)
        emit(
            index,
            "La lectura directa de MaterialTheme.$member usa el tema de Material. Lee $role del objeto del tema del design system.",
            ambiguous,
        )
    }

    private fun checkCall(index: Int) {
        if (syntax[index - 1] in setOf("fun", "class", "interface", "object", "@", "::")) {
            return
        }
        val arguments = syntax.arguments(index + 1)
        val typography = arguments.filter { it.name in typographyArguments }
        val alpha = arguments.firstOrNull { it.name == "alpha" && isNumber(it.expression) }
        val callee = syntax[index]
        if (callee == "copy") {
            val receiver = syntax.receiver(index) ?: return
            if (typography.isEmpty() && alpha == null) {
                return
            }
            val kind = valueKind(receiver)
            if (kind in setOf(ValueKind.Typography, ValueKind.Unknown)) {
                typography.forEach { emitTypography(it, kind == ValueKind.Unknown) }
            }
            if (alpha != null && kind in setOf(ValueKind.Color, ValueKind.Unknown)) {
                emit(
                    alpha.start,
                    "copy(alpha = …) fija una transparencia. Usa un valor de Alpha con nombre.",
                    kind == ValueKind.Unknown,
                )
            }
            return
        }

        val matches = candidates(index)
        val ambiguous = matches.size > 1
        val shape = matches.firstOrNull { it in cornerShapes }
        when {
            COLOR in matches && concreteColor(arguments) ->
                emit(index, "Color(...) fija un color. Usa un color por rol de <Prefijo>Theme.colors.", ambiguous)
            "$FOUNDATION.isSystemInDarkTheme" in matches ->
                emit(index, "isSystemInDarkTheme() consulta el sistema. Lee <Prefijo>Theme.isDark.", ambiguous)
            shape != null -> checkShape(index, shape, arguments, ambiguous)
        }
        for (argument in typography) {
            val parameter = requireNotNull(argument.name)
            if (matches.any { hasTypographyArgument(it, parameter) }) {
                emitTypography(argument, ambiguous)
            }
        }
    }

    private fun checkShape(
        index: Int,
        shape: String,
        arguments: List<DesignArgument>,
        ambiguous: Boolean,
    ) {
        val kinds = arguments.map { valueKind(it.expression) }.filterNot { it == ValueKind.Shape }
        if (kinds.isEmpty()) {
            return
        }
        val unresolved = kinds.all { it == ValueKind.Unknown }
        emit(
            index,
            "${shape.substringAfterLast('.')}(...) fija una medida. Usa una forma de <Prefijo>Theme.shapes.",
            ambiguous || unresolved,
        )
    }

    private fun hasTypographyArgument(
        name: String,
        parameter: String,
    ): Boolean {
        if (name in textStyles) {
            return true
        }
        val pkg = name.substringBeforeLast('.')
        if (pkg != MATERIAL && pkg != "${MATERIAL}3" && pkg != FOUNDATION &&
            !pkg.startsWith("$FOUNDATION.")
        ) {
            return false
        }
        return name == "$FOUNDATION.text.BasicText" || name in materialText ||
            names.takesTypographyArgument(name, parameter)
    }

    private fun emitTypography(
        argument: DesignArgument,
        ambiguous: Boolean,
    ) = emit(
        argument.start,
        "${argument.name} fija una propiedad tipográfica. Usa un rol de <Prefijo>Theme.typography.",
        ambiguous,
    )

    private fun candidates(index: Int): Set<String> {
        val receiver = syntax.receiver(index)
        val path = if (receiver == null) {
            listOf(syntax[index])
        } else {
            syntax.path(receiver)?.plus(syntax[index]) ?: return emptySet()
        }
        return resolve(path, index)
    }

    private fun resolve(
        path: List<String>,
        at: Int,
    ): Set<String> {
        val binding = scopes.binding(path.first(), at) ?: return names.candidates(path)
        val symbol = binding.symbol
        return if (symbol is KSTypeAlias || (symbol?.parentDeclaration == null && symbol?.qualifiedName != null)) {
            setOfNotNull(symbol.designName()?.let { (listOf(it) + path.drop(1)).joinToString(".") })
        } else {
            emptySet()
        }
    }

    private fun valueKind(
        range: IntRange,
        visited: Set<Int> = emptySet(),
    ): ValueKind {
        val expression = syntax.unwrap(range)
        if (expression.isEmpty() || expression.first in visited) {
            return ValueKind.Unknown
        }
        if (isNumber(expression) || (syntax.isNumber(expression.first) && syntax.isDot(expression.first + 1))) {
            return ValueKind.Other
        }
        val path = syntax.path(expression)
        if (path != null) {
            val matches = resolve(path, expression.first)
            if (matches.isNotEmpty() && matches.all { it.startsWith("$COLOR.") }) {
                return ValueKind.Color
            }
            val binding = scopes.binding(path.first(), expression.first)
            if (path.size == 1 && binding != null) {
                val initializer = binding.initializer?.let { valueKind(it, visited + expression.first) }
                if (initializer == ValueKind.Shape) {
                    return initializer
                }
                val className = (binding.symbol as? KSPropertyDeclaration)
                    ?.type
                    ?.resolve()
                    ?.declaration
                    ?.designName()
                if (className != null) {
                    return kindOfType(className)
                }
                binding.type?.let { type ->
                    val resolved = syntax.path(type)?.let { resolve(it, type.first).singleOrNull() }
                    if (resolved != null) {
                        return kindOfType(resolved)
                    }
                    if (scopes.binding(syntax[type.first], type.first) != null) {
                        return ValueKind.Other
                    }
                    return ValueKind.Unknown
                }
                if (initializer != null) {
                    return initializer
                }
            }
            val roles = (matches + path.joinToString(".")).mapNotNull(::themeRole).toSet()
            if (roles.size == 1) {
                return roles.single()
            }
            if (matches.size == 1) {
                names.propertyType(matches.single())?.let { return kindOfType(it) }
            }
        }

        val open = syntax.pair(expression.last)
        if (syntax[expression.last] == ")" && open > expression.first && syntax.isName(open - 1)) {
            val callee = open - 1
            if (syntax[callee] == "copy") {
                val receiver = syntax.receiver(callee) ?: return ValueKind.Unknown
                return valueKind(receiver, visited + expression.first)
            }
            val matches = candidates(callee)
            if (matches.size == 1) {
                return kindOfType(matches.single())
            }
            if (scopes.binding(syntax[callee], callee) != null) {
                return ValueKind.Other
            }
        }
        return ValueKind.Unknown
    }

    private fun concreteColor(arguments: List<DesignArgument>): Boolean {
        val first = arguments.firstOrNull()?.expression?.let(syntax::unwrap)
        if (first != null && first.first == first.last && syntax.isNumber(first.first) &&
            syntax[first.first].startsWith(
                "0x",
                ignoreCase = true,
            )
        ) {
            return true
        }
        return listOf("red", "green", "blue").withIndex().all { (index, name) ->
            val argument =
                arguments.firstOrNull { it.name == name } ?: arguments.getOrNull(index)?.takeIf { it.name == null }
            argument != null && isNumber(argument.expression)
        }
    }

    private fun isNumber(range: IntRange): Boolean {
        val expression = syntax.unwrap(range)
        if (expression.isEmpty()) {
            return false
        }
        val start = expression.first + if (syntax[expression.first] in setOf("+", "-")) 1 else 0
        return start == expression.last && syntax.isNumber(start)
    }

    private fun emit(
        index: Int,
        message: String,
        ambiguous: Boolean,
    ) = report(syntax.line(index), message, ambiguous)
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
    val root = path.indexOfFirst { it.endsWith("Theme") }
    if (root < 0) {
        return null
    }
    return when (path.getOrNull(root + 1)) {
        "colors", "colorScheme" -> ValueKind.Color
        "typography" -> ValueKind.Typography
        "shapes" -> ValueKind.Shape
        else -> null
    }
}
