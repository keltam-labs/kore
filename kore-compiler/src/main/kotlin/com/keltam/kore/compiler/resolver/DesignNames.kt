package com.keltam.kore.compiler.resolver

import com.google.devtools.ksp.KspExperimental
import com.google.devtools.ksp.processing.Resolver
import com.google.devtools.ksp.symbol.KSDeclaration
import com.google.devtools.ksp.symbol.KSFile
import com.google.devtools.ksp.symbol.KSFunctionDeclaration
import com.google.devtools.ksp.symbol.KSPropertyDeclaration
import com.google.devtools.ksp.symbol.KSTypeAlias

internal class DesignNames(
    private val syntax: DesignSyntax,
    private val file: KSFile,
    private val resolver: Resolver,
    private val moduleNames: Map<String, List<KSDeclaration>>,
) {
    private val explicit = mutableMapOf<String, String>()
    private val stars = mutableListOf<String>()
    private val packageAliases = mutableMapOf<String, Map<String, KSTypeAlias>>()
    private val cache = mutableMapOf<String, List<KSDeclaration>>()
    val directives = mutableSetOf<Int>()

    init {
        for (index in syntax.indices) {
            if (syntax.parent(index) >= 0 || syntax[index] !in setOf("package", "import")) {
                continue
            }
            val start = index + 1
            val end = syntax.pathEnd(start)
            val path = syntax.path(start..end)?.joinToString(".") ?: continue
            var last = end
            if (syntax[index] == "import") {
                when {
                    syntax[end + 1] == "." && syntax[end + 2] == "*" -> {
                        stars += path
                        last += 2
                    }
                    syntax[end + 1] == "as" -> {
                        explicit[syntax[end + 2]] = path
                        last += 2
                    }
                    else -> explicit[syntax[end]] = path
                }
            }
            directives += index..last
        }
    }

    fun isExplicitImport(name: String): Boolean = name in explicit

    fun candidates(path: List<String>): Set<String> {
        val head = path.first()
        val suffix = path.drop(1)
        val localPackage = file.packageName.asString()
        val samePackage = if (localPackage.isEmpty()) head else "$localPackage.$head"
        explicit[head]?.let { return expand(it, suffix) }
        if (declarations(samePackage).isNotEmpty()) {
            return expand(samePackage, suffix)
        }
        if (path.size > 1 && head in setOf("androidx", "kotlin")) {
            return setOf(path.joinToString("."))
        }

        return stars.flatMapTo(mutableSetOf()) { prefix ->
            val imported = "$prefix.$head"
            if (declarations(imported).isNotEmpty()) {
                expand(imported, suffix)
            } else {
                emptySet()
            }
        }
    }

    private fun expand(
        name: String,
        suffix: List<String>,
    ): Set<String> {
        // Permite importar miembros y expandir el alias que actúa como receptor.
        val direct = (listOf(name) + suffix).joinToString(".")
        val expanded = declarations(name).mapNotNull { it.expandedDeclaration().qualifiedName?.asString() }
        if (expanded.isEmpty()) {
            return setOf(direct)
        }
        return expanded.mapTo(mutableSetOf()) { (listOf(it) + suffix).joinToString(".") }
    }

    fun takesTypographyArgument(
        name: String,
        parameter: String,
    ): Boolean = declarations(name).filterIsInstance<KSFunctionDeclaration>().any { function ->
        function.parameters.any { it.name?.asString() == parameter }
    }

    fun propertyType(name: String): String? = declarations(
        name,
    ).filterIsInstance<KSPropertyDeclaration>().singleOrNull()?.type?.resolve()?.declaration?.designName()

    @OptIn(KspExperimental::class)
    private fun alias(name: String): KSTypeAlias? {
        val packageName = name.substringBeforeLast('.', "")
        return packageAliases.getOrPut(packageName) {
            resolver
                .getDeclarationsFromPackage(packageName)
                .filterIsInstance<KSTypeAlias>()
                .associateBy { it.simpleName.asString() }
        }[name.substringAfterLast('.')]
    }

    private fun declarations(name: String): List<KSDeclaration> = cache.getOrPut(name) {
        moduleNames[name]?.let { return@getOrPut it }
        val key = resolver.getKSNameFromString(name)
        listOfNotNull(resolver.getClassDeclarationByName(key) ?: alias(name)) +
            resolver
                .getFunctionDeclarationsByName(
                    key,
                    includeTopLevel = true,
                ).toList() +
            listOfNotNull(
                resolver.getPropertyDeclarationByName(
                    key,
                    includeTopLevel = true,
                ),
            )
    }
}

internal fun KSDeclaration.designName(): String? = expandedDeclaration().qualifiedName?.asString()
