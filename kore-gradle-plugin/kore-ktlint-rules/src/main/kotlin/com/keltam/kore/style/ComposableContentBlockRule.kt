package com.keltam.kore.style

import com.pinterest.ktlint.rule.engine.core.api.ifAutocorrectAllowed
import com.pinterest.ktlint.rule.engine.core.api.indent20
import com.pinterest.ktlint.rule.engine.core.api.upsertWhitespaceBeforeMe
import org.jetbrains.kotlin.com.intellij.lang.ASTNode
import org.jetbrains.kotlin.com.intellij.psi.util.PsiTreeUtil
import org.jetbrains.kotlin.lexer.KtTokens
import org.jetbrains.kotlin.psi.KtCallExpression
import org.jetbrains.kotlin.psi.KtDotQualifiedExpression
import org.jetbrains.kotlin.psi.KtExpression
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
        val statements = body.statements
        if (statements.isEmpty() || !statements.all { it.isContentCall() }) {
            return
        }
        val close = lambda.functionLiteral.rBrace ?: return
        val start = body.node
        val missingBreaks = statements.drop(1).filterNot { it.node.startsLine() }
        if (start.startsLine() && close.node.startsLine() && missingBreaks.isEmpty()) {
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
            if (missingBreaks.isNotEmpty()) {
                start
                    .getChildren(null)
                    .filter { it.elementType == KtTokens.SEMICOLON }
                    .forEach { start.removeChild(it) }
                missingBreaks.forEach { it.node.upsertWhitespaceBeforeMe("$indent    ") }
            }
            close.node.upsertWhitespaceBeforeMe(indent)
        }
    }
}

internal fun KtExpression.isContentCall(): Boolean {
    val call = when (this) {
        is KtCallExpression -> this
        is KtDotQualifiedExpression -> selectorExpression as? KtCallExpression ?: return false
        else -> return false
    }
    val callee = call.calleeExpression as? KtNameReferenceExpression ?: return false
    val name = callee.getReferencedName()
    return name == "content" || name.firstOrNull()?.isUpperCase() == true
}
