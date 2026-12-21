package com.keltam.kore.style

import org.jetbrains.kotlin.KtNodeTypes
import org.jetbrains.kotlin.KtSourceElement
import org.jetbrains.kotlin.diagnostics.DiagnosticReporter
import org.jetbrains.kotlin.diagnostics.KtDiagnosticFactoryToRendererMap
import org.jetbrains.kotlin.diagnostics.KtDiagnosticsContainer
import org.jetbrains.kotlin.diagnostics.error1
import org.jetbrains.kotlin.diagnostics.rendering.BaseDiagnosticRendererFactory
import org.jetbrains.kotlin.diagnostics.rendering.CommonRenderers
import org.jetbrains.kotlin.diagnostics.reportOn
import org.jetbrains.kotlin.fir.analysis.checkers.MppCheckerKind
import org.jetbrains.kotlin.fir.analysis.checkers.context.CheckerContext
import org.jetbrains.kotlin.fir.analysis.checkers.expression.FirExpressionChecker
import org.jetbrains.kotlin.fir.expressions.FirAnnotationCall
import org.jetbrains.kotlin.fir.expressions.FirCall
import org.jetbrains.kotlin.fir.expressions.FirDelegatedConstructorCall
import org.jetbrains.kotlin.fir.expressions.FirFunctionCall
import org.jetbrains.kotlin.fir.expressions.FirFunctionCallOrigin
import org.jetbrains.kotlin.fir.expressions.FirImplicitInvokeCall
import org.jetbrains.kotlin.fir.expressions.resolvedArgumentMapping
import org.jetbrains.kotlin.fir.references.FirResolvedNamedReference
import org.jetbrains.kotlin.fir.resolve.getContainingClassSymbol
import org.jetbrains.kotlin.fir.symbols.impl.FirFunctionSymbol
import org.jetbrains.kotlin.name.render
import org.jetbrains.kotlin.psi.KtElement
import java.io.File

internal object E3 : KtDiagnosticsContainer() {
    // FIR uppercases @Suppress names before comparing them.
    @Suppress("ktlint:standard:property-naming")
    val KORE_POSITIONAL_ARGUMENT by error1<KtElement, String>()

    override fun getRendererFactory() = object : BaseDiagnosticRendererFactory() {
        // BaseDiagnosticRendererFactory requires this name.
        @Suppress("ktlint:standard:property-naming")
        override val MAP by KtDiagnosticFactoryToRendererMap("Kore") {
            it.put(KORE_POSITIONAL_ARGUMENT, "[Kore] E3: name the argument: `{0} = …`", CommonRenderers.STRING)
        }
    }
}

internal class NamedArgumentsChecker(
    private val fixes: Fixes?,
    private val generated: File?,
) : FirExpressionChecker<FirCall>(MppCheckerKind.Common) {
    context(context: CheckerContext, reporter: DiagnosticReporter)
    override fun check(expression: FirCall) {
        val reference = when (expression) {
            is FirFunctionCall -> {
                if (expression.origin != FirFunctionCallOrigin.Regular && expression !is FirImplicitInvokeCall) {
                    return
                }
                expression.calleeReference
            }
            is FirAnnotationCall -> expression.calleeReference
            is FirDelegatedConstructorCall -> expression.calleeReference
            else -> return
        }
        val symbol = (reference as? FirResolvedNamedReference)?.resolvedSymbol as? FirFunctionSymbol<*> ?: return
        if (!symbol.resolvedStatus.hasStableParameterNames) {
            return
        }
        val path = context.containingFile?.path ?: return
        if (context.containingFileSymbol?.moduleData?.isCommon == true && symbol.isMultiplatformDeclaration()) {
            return
        }
        // Fix mode bypasses the FIR reporter. Honor the same suppression.
        if (fixes != null && E3.KORE_POSITIONAL_ARGUMENT.name in context.suppressedDiagnostics) {
            return
        }
        if (path.isBuildOutput() || (generated != null && File(path).startsWith(generated))) {
            return
        }
        for ((argument, parameter) in expression.resolvedArgumentMapping ?: return) {
            if (parameter.isVararg) {
                continue
            }
            val source = argument.source ?: continue
            val offset = source.positionalOffset() ?: continue
            val name = parameter.name.render()
            if (fixes == null) {
                reporter.reportOn(source, E3.KORE_POSITIONAL_ARGUMENT, name)
            } else {
                fixes.add(path, offset, name)
            }
        }
    }
}

// An actual declaration may alias a Java type on another target even if its names are stable here.
private fun FirFunctionSymbol<*>.isMultiplatformDeclaration(): Boolean {
    if (resolvedStatus.isExpect || resolvedStatus.isActual) {
        return true
    }
    val owner = getContainingClassSymbol() ?: return false
    return owner.resolvedStatus.isExpect || owner.resolvedStatus.isActual ||
        owner.classId.asSingleFqName().asString() in platformAliases
}

// Kotlin 2.5 klibs discard the actual flag. These classes alias Java types on the JVM. Match fully qualified
// names to avoid exempting application classes with the same name.
private val platformAliases = setOf(
    "kotlin.ArithmeticException",
    "kotlin.AssertionError",
    "kotlin.ClassCastException",
    "kotlin.ConcurrentModificationException",
    "kotlin.Error",
    "kotlin.Exception",
    "kotlin.IllegalArgumentException",
    "kotlin.IllegalStateException",
    "kotlin.IndexOutOfBoundsException",
    "kotlin.NoSuchElementException",
    "kotlin.NullPointerException",
    "kotlin.NumberFormatException",
    "kotlin.RuntimeException",
    "kotlin.UnsupportedOperationException",
    "kotlin.collections.ArrayList",
    "kotlin.collections.HashMap",
    "kotlin.collections.HashSet",
    "kotlin.collections.LinkedHashMap",
    "kotlin.collections.LinkedHashSet",
    "kotlin.coroutines.cancellation.CancellationException",
    "kotlin.text.StringBuilder",
    "kotlinx.io.IOException",
    "okio.EOFException",
    "okio.FileNotFoundException",
    "okio.IOException",
)

// After src/<sourceSet>/kotlin or java, even build/generated can be a package.
private val sourceRoot = Regex("""(?:^|/)src/[^/]+/(?:kotlin|java)/""")

private fun String.isBuildOutput(): Boolean {
    if ("build" !in this) {
        return false
    }
    val path = File(this).invariantSeparatorsPath
    return (path.startsWith("build/") || "/build/" in path) && !sourceRoot.containsMatchIn(path)
}

// FIR resolves the parameter but strips the name and parentheses from the expression. Only VALUE_ARGUMENT
// supports insertion. A trailing lambda lives in LAMBDA_ARGUMENT.
private fun KtSourceElement.positionalOffset(): Int? {
    var node = lighterASTNode
    while (true) {
        val parent = treeStructure.getParent(node) ?: return null
        when (parent.tokenType) {
            KtNodeTypes.VALUE_ARGUMENT -> {
                if (parent.startOffset != node.startOffset) {
                    return null
                }
                return startOffset + node.startOffset - lighterASTNode.startOffset
            }
            KtNodeTypes.LAMBDA_ARGUMENT -> return null
        }
        node = parent
    }
}
