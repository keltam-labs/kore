package com.keltam.kore.style

import com.pinterest.ktlint.rule.engine.core.api.ifAutocorrectAllowed
import com.pinterest.ktlint.rule.engine.core.api.indent20
import com.pinterest.ktlint.rule.engine.core.api.upsertWhitespaceBeforeMe
import org.jetbrains.kotlin.com.intellij.lang.ASTNode
import org.jetbrains.kotlin.com.intellij.psi.util.PsiTreeUtil
import org.jetbrains.kotlin.psi.KtCallExpression
import org.jetbrains.kotlin.psi.KtDotQualifiedExpression
import org.jetbrains.kotlin.psi.KtLambdaArgument
import org.jetbrains.kotlin.psi.KtLambdaExpression
import org.jetbrains.kotlin.psi.KtNameReferenceExpression
import org.jetbrains.kotlin.psi.KtNamedFunction
import org.jetbrains.kotlin.psi.KtValueArgument

internal class ComposableContentBlockRule : KoreRule("composable-content-block") {
    override fun beforeVisitChildNodes(
        node: ASTNode,
        emit: Emit,
    ) {
        val lambda = node.psi as? KtLambdaExpression ?: return
        val argument = lambda.parent as? KtValueArgument ?: return
        if (argument !is KtLambdaArgument && !argument.isNamed()) {
            return
        }
        val body = lambda.bodyExpression ?: return
        val expression = body.statements
            .singleOrNull() ?: return
        val call = when (expression) {
            is KtCallExpression -> expression
            is KtDotQualifiedExpression -> expression.selectorExpression as? KtCallExpression ?: return
            else -> return
        }
        val callee = call.calleeExpression as? KtNameReferenceExpression ?: return
        val first = callee
            .getReferencedName()
            .firstOrNull() ?: return
        val close = lambda.functionLiteral.rBrace ?: return
        val start = body.node
        if (!first.isUpperCase() || (start.startsLine() && close.node.startsLine())) {
            return
        }
        val function = PsiTreeUtil.getParentOfType(lambda, KtNamedFunction::class.java) ?: return
        if (function.annotationEntries.none { it.shortName?.asString() == "Composable" } ||
            !PsiTreeUtil.isAncestor(function.bodyExpression, lambda, false)
        ) {
            return
        }
        emit(node.startOffset, "El contenido del composable va en bloque", true).ifAutocorrectAllowed {
            val indent = node.indent20
            start.upsertWhitespaceBeforeMe("$indent    ")
            close.node.upsertWhitespaceBeforeMe(indent)
        }
    }
}
