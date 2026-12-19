package com.keltam.kore.compiler.resolver

import com.google.devtools.ksp.symbol.FileLocation
import com.google.devtools.ksp.symbol.KSAnnotated
import com.google.devtools.ksp.symbol.KSClassDeclaration
import com.google.devtools.ksp.symbol.KSDeclaration
import com.google.devtools.ksp.symbol.KSFile
import com.google.devtools.ksp.symbol.KSFunctionDeclaration
import com.google.devtools.ksp.symbol.KSPropertyDeclaration
import com.google.devtools.ksp.symbol.KSTypeAlias
import com.keltam.kore.compiler.KoreNames

internal class DesignScopes(
    private val syntax: DesignSyntax,
    file: KSFile,
    annotatedDeclarations: List<KSDeclaration>,
    report: (Int, String, Boolean) -> Unit,
) {
    private val declarations = syntax.indices.mapNotNull(transform = ::readDeclaration)
    private val bindings = mutableMapOf<String, MutableList<DesignBinding>>()
    private val lambdaParameters = mutableSetOf<Int>()
    private val exemptions = mutableListOf<IntRange>()
    private val fileEnd = syntax.indices.last
    private val classBodies = declarations
        .filter { syntax[it.keyword] in setOf("class", "object", "interface") }
        .map { syntax.pair(index = it.end) }
        .toSet()

    init {
        val symbols = (file.designDeclarations().toList() + annotatedDeclarations).distinct()
        val locations = symbols.groupBy { it.simpleName.asString() to (it.location as? FileLocation)?.lineNumber }
        for (declaration in declarations) {
            val name = syntax[declaration.name]
            val symbol = (
                locations[name to syntax.line(index = declaration.name)].orEmpty() +
                    locations[name to syntax.line(index = declaration.keyword)].orEmpty()
            ).distinct().singleOrNull {
                it.matches(keyword = syntax[declaration.keyword])
            }
            val parent = syntax.parent(index = declaration.keyword)
            val isLocalProperty = parent >= 0 && parent !in classBodies && syntax[declaration.keyword] in properties
            val visibleFrom = if (isLocalProperty) declaration.end + 1 else parent + 1
            val visibleUntil = if (parent < 0) fileEnd else syntax.pair(index = parent)
            bind(
                name = name,
                scope = visibleFrom..visibleUntil,
                type = declaration.type,
                initializer = declaration.initializer,
                symbol = symbol,
            )
            for (parameters in declaration.parameters) {
                for (argument in syntax.arguments(open = parameters)) {
                    val index = argument.start + if (syntax[argument.start] in properties) 1 else 0
                    if (syntax.isName(index = index) && syntax[index + 1] == ":") {
                        bind(
                            name = syntax[index],
                            scope = index..declaration.end,
                            type = typeAt(start = index + 2),
                        )
                    }
                }
            }
            if (symbol != null && (
                    outsideTheme(
                        owner = symbol,
                        report = report,
                    ) || symbol.isPreview()
                )
            ) {
                exemptions += declaration.keyword..declaration.end
            }
        }
        checkLambdaParameters()
        if (outsideTheme(
                owner = file,
                report = report,
            )
        ) {
            exemptions += syntax.indices
        }
    }

    fun isLambdaParameter(index: Int): Boolean = index in lambdaParameters

    fun excludes(index: Int): Boolean = exemptions.any { index in it }

    fun binding(
        name: String,
        at: Int,
    ): DesignBinding? = bindings[name]?.filter { at in it.scope }?.minByOrNull { it.scope.last - it.scope.first }

    private fun bind(
        name: String,
        scope: IntRange,
        type: IntRange? = null,
        initializer: IntRange? = null,
        symbol: KSDeclaration? = null,
    ) {
        bindings
            .getOrPut(
                key = name,
                defaultValue = ::mutableListOf,
            ).add(
                element = DesignBinding(
                    scope = scope,
                    type = type,
                    initializer = initializer,
                    symbol = symbol,
                ),
            )
    }

    private fun readDeclaration(index: Int): SourceDeclaration? {
        val keyword = syntax[index]
        if (keyword !in declarationKeywords || syntax.isDot(index = index - 1)) {
            return null
        }
        var name = index + 1
        val container = syntax.parent(index = index)
        val limit = if (container < 0) syntax.indices.last else syntax.pair(index = container) - 1
        val parameters = mutableListOf<Int>()
        if (keyword == "fun") {
            val open = syntax.direct(range = name..limit).firstOrNull {
                syntax[it] in setOf("(", "{", "=", ";") || (it > name && syntax[it] in declarationKeywords)
            } ?: return null
            if (syntax[open] != "(") {
                return null
            }
            name = open - 1
        }
        if (!syntax.isName(index = name) || syntax[name] in declarationKeywords) {
            return null
        }
        var type: IntRange? = null
        for (part in syntax.direct(range = name + 1..limit)) {
            val token = syntax[part]
            when {
                keyword in properties && accessorAt(start = part) != null ->
                    return SourceDeclaration(
                        keyword = index,
                        name = name,
                        end = propertyEnd(
                            initialEnd = part - 1,
                            limit = limit,
                        ),
                        parameters = parameters,
                        type = type,
                    )
                token == ":" && keyword in properties -> type = typeAt(start = part + 1)
                token == "(" && keyword in setOf("class", "fun") -> parameters += part
                token == "{" -> return SourceDeclaration(
                    keyword = index,
                    name = name,
                    end = syntax.pair(index = part),
                    parameters = parameters,
                    type = type,
                )
                token == "=" && keyword in properties + "fun" -> {
                    val end = expressionEnd(
                        start = part + 1,
                        limit = limit,
                        stopAtAccessor = keyword in properties,
                    )
                    val declarationEnd = if (keyword in
                        properties
                    ) {
                        propertyEnd(
                            initialEnd = end,
                            limit = limit,
                        )
                    } else {
                        end
                    }
                    return SourceDeclaration(
                        keyword = index,
                        name = name,
                        end = declarationEnd,
                        parameters = parameters,
                        type = type,
                        initializer =
                            part + 1..end,
                    )
                }
                part > name && (
                    token in declarationKeywords || token in setOf(";", "@", "}") ||
                        (
                            syntax.line(index = part) > syntax.line(index = part - 1) &&
                                (keyword in properties || keyword == "typealias")
                        )
                ) ->
                    return SourceDeclaration(
                        keyword = index,
                        name = name,
                        end = part - 1,
                        parameters = parameters,
                        type = type,
                    )
            }
        }
        return SourceDeclaration(
            keyword = index,
            name = name,
            end = limit,
            parameters = parameters,
            type = type,
        )
    }

    private fun accessorAt(start: Int): Int? {
        var index = start
        while (syntax[index] == "@" && syntax.isName(index = index + 1)) {
            index = syntax.pathEnd(start = index + 1) + 1
            if (syntax[index] == "(") {
                index = syntax.pair(index = index) + 1
            }
        }
        return index.takeIf { syntax[it] in setOf("get", "set") && syntax[it + 1] == "(" }
    }

    private fun propertyEnd(
        initialEnd: Int,
        limit: Int,
    ): Int {
        var end = initialEnd
        while (end < limit) {
            val accessor = accessorAt(start = end + 1) ?: break
            val parametersEnd = syntax.pair(index = accessor + 1)
            if (parametersEnd < 0) {
                break
            }
            val body = syntax.direct(range = parametersEnd + 1..limit).firstOrNull {
                syntax[it] in setOf("=", "{", ";", "@") || syntax[it] in declarationKeywords ||
                    accessorAt(start = it) != null
            } ?: parametersEnd
            end = when (syntax[body]) {
                "=" -> expressionEnd(
                    start = body + 1,
                    limit = limit,
                    stopAtAccessor = true,
                )
                "{" -> syntax.pair(index = body).takeIf { it > parametersEnd } ?: break
                else -> parametersEnd
            }
        }
        return end
    }

    private fun expressionEnd(
        start: Int,
        limit: Int,
        stopAtAccessor: Boolean = false,
    ): Int {
        for (part in syntax.direct(range = start..limit)) {
            if (part > start && (
                    (stopAtAccessor && accessorAt(start = part) != null) || syntax[part] in setOf(";", ",", "@") ||
                        (
                            syntax.line(
                                index = part,
                            ) > syntax.line(index = part - 1) && !syntax.isDot(index = part) &&
                                !syntax.isDot(index = part - 1) &&
                                syntax[part] !in setOf("{", "(", "?:", "else") &&
                                syntax[part - 1] !in setOf("+", "-", "*", "/", "?:", "=", "->")
                        )
                )
            ) {
                return part - 1
            }
        }
        return limit
    }

    private fun typeAt(start: Int): IntRange? = if (syntax.isName(
            index = start,
        )
    ) {
        start..syntax.pathEnd(start = start)
    } else {
        null
    }

    private fun checkLambdaParameters() {
        for (arrow in syntax.indices.filter { syntax[it] == "->" }) {
            val open = syntax.parent(index = arrow)
            if (syntax[open] != "{") {
                continue
            }
            val before = open - 1
            if (syntax[before] == "when" ||
                (syntax[before] == ")" && syntax[syntax.pair(index = before) - 1] == "when")
            ) {
                continue
            }
            val header = syntax.direct(range = open + 1 until arrow).toList()
            if (header.isEmpty() ||
                header.any { syntax[it] in setOf("=", ";", "val", "when", "is", "else", "->") }
            ) {
                continue
            }
            for (index in header.filter { it == open + 1 || syntax[it - 1] == "," }) {
                val parameters = when {
                    syntax.isName(index = index) -> listOf(element = index)
                    syntax[index] == "(" ->
                        syntax
                            .arguments(
                                open = index,
                            ).map { it.start }
                            .filter(predicate = syntax::isName)
                    else -> emptyList()
                }
                for (parameter in parameters) {
                    lambdaParameters += parameter
                    val type = if (syntax[parameter + 1] == ":") typeAt(start = parameter + 2) else null
                    bind(
                        name = syntax[parameter],
                        scope = arrow + 1 until syntax.pair(index = open),
                        type = type,
                    )
                }
            }
        }
    }
}

internal data class DesignBinding(
    val scope: IntRange,
    val type: IntRange?,
    val initializer: IntRange?,
    val symbol: KSDeclaration?,
)

private data class SourceDeclaration(
    val keyword: Int,
    val name: Int,
    val end: Int,
    val parameters: List<Int>,
    val type: IntRange?,
    val initializer: IntRange? = null,
)

private val properties = setOf("val", "var")
private val declarationKeywords = properties + setOf("fun", "class", "object", "interface", "typealias")

private fun KSDeclaration.matches(keyword: String) = when (keyword) {
    "fun" -> this is KSFunctionDeclaration
    "typealias" -> this is KSTypeAlias
    "val", "var" -> this is KSPropertyDeclaration
    else -> this is KSClassDeclaration
}

private fun outsideTheme(
    owner: KSAnnotated,
    report: (Int, String, Boolean) -> Unit,
): Boolean {
    val annotation = owner.findAnnotation(fqn = KoreNames.OUTSIDE_THEME) ?: return false
    if ((annotation.argument(name = "reason") as? String).isNullOrBlank()) {
        val line = (annotation.location as? FileLocation)?.lineNumber ?: 1
        report(line, "@OutsideTheme requiere un motivo no vacío. Explica por qué la pieza queda fuera del tema.", false)
        return false
    }
    return true
}

private fun KSDeclaration.isPreview(): Boolean = when (this) {
    is KSClassDeclaration -> previewProviders.any(predicate = ::isOrExtends)
    is KSFunctionDeclaration -> annotations.any {
        val name = it.annotationType
            .resolve()
            .declaration
            .designName()
        name in previewAnnotations ||
            name?.let { it.startsWith(prefix = "com.keltam.kore.") && it.endsWith(suffix = "Preview") } == true
    }
    else -> false
}

private val previewProviders = setOf(
    "androidx.compose.ui.tooling.preview.PreviewParameterProvider",
    "org.jetbrains.compose.ui.tooling.preview.PreviewParameterProvider",
)
private val previewAnnotations = previewProviders.map { it.substringBeforeLast(delimiter = '.') + ".Preview" }.toSet()
