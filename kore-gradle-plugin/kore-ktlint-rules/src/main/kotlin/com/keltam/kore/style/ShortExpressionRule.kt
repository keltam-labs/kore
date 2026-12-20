package com.keltam.kore.style

import com.pinterest.ktlint.rule.engine.core.api.column
import com.pinterest.ktlint.rule.engine.core.api.editorconfig.EditorConfig
import com.pinterest.ktlint.rule.engine.core.api.editorconfig.MAX_LINE_LENGTH_PROPERTY
import com.pinterest.ktlint.rule.engine.core.api.ifAutocorrectAllowed
import com.pinterest.ktlint.rule.engine.core.api.indent20
import com.pinterest.ktlint.rule.engine.core.api.upsertWhitespaceBeforeMe
import org.jetbrains.kotlin.com.intellij.lang.ASTNode
import org.jetbrains.kotlin.com.intellij.psi.PsiComment
import org.jetbrains.kotlin.com.intellij.psi.PsiElement
import org.jetbrains.kotlin.com.intellij.psi.PsiWhiteSpace
import org.jetbrains.kotlin.com.intellij.psi.util.PsiTreeUtil
import org.jetbrains.kotlin.psi.KtAnnotatedExpression
import org.jetbrains.kotlin.psi.KtBinaryExpression
import org.jetbrains.kotlin.psi.KtBlockExpression
import org.jetbrains.kotlin.psi.KtCallExpression
import org.jetbrains.kotlin.psi.KtFunctionLiteral
import org.jetbrains.kotlin.psi.KtIfExpression
import org.jetbrains.kotlin.psi.KtLambdaArgument
import org.jetbrains.kotlin.psi.KtLambdaExpression
import org.jetbrains.kotlin.psi.KtNamedFunction
import org.jetbrains.kotlin.psi.KtProperty
import org.jetbrains.kotlin.psi.KtQualifiedExpression
import org.jetbrains.kotlin.psi.KtValueArgumentList
import org.jetbrains.kotlin.psi.psiUtil.parents

internal class ShortExpressionRule : KoreRule("short-expression", setOf(MAX_LINE_LENGTH_PROPERTY)) {
    private var limit = 0

    override fun beforeFirstNode(editorConfig: EditorConfig) {
        limit = editorConfig[MAX_LINE_LENGTH_PROPERTY]
    }

    // De dentro hacia fuera: al llegar al if ya conocemos el ancho real de su condición.
    override fun afterVisitChildNodes(
        node: ASTNode,
        emit: Emit,
    ) {
        when (val element = node.psi) {
            is KtValueArgumentList -> element.joinArgument(emit)
            is KtBinaryExpression -> element.joinOperator(emit)
            is KtIfExpression -> element.joinCondition(emit)
        }
    }

    private fun KtValueArgumentList.joinArgument(emit: Emit) {
        val arg = arguments.singleOrNull() ?: return
        val close = rightParenthesis ?: return
        if (!arg.isNamed() || (!arg.node.startsLine() && !close.node.startsLine())) {
            return
        }
        if ('\n' in arg.text || arg.getArgumentExpression().isModifierChain() || hasComment()) {
            return
        }
        val call = parent
        val tail = if (call is KtCallExpression && call.textRange.endOffset == textRange.endOffset) {
            call.lineTail()
        } else {
            close.remainingLineLength()
        }
        val width = node.column - 1 + arg.textLength + 2 + tail
        val body = if (width > limit) movableBody(width) ?: return else null
        val lambda = simpleLambda(arg.textLength + 2)
        emit(node.startOffset, "Deja el argumento corto en una línea", true).ifAutocorrectAllowed {
            if (body != null) {
                body.node.upsertWhitespaceBeforeMe("${body.node.indent20}    ")
            }
            trailingComma?.let { node.removeChild(it.node) }
            arg.removeSpaceBefore()
            close.removeSpaceBefore()
            if (lambda != null) {
                lambda.bodyExpression?.node?.upsertWhitespaceBeforeMe(" ")
                lambda.functionLiteral.rBrace
                    ?.node
                    ?.upsertWhitespaceBeforeMe(" ")
            }
        }
    }

    // Si la firma es larga, parte después del igual solo si cabe el cuerpo completo.
    private fun KtValueArgumentList.movableBody(width: Int): PsiElement? {
        val function = PsiTreeUtil.getParentOfType(this, KtNamedFunction::class.java) ?: return null
        val body = function.bodyExpression ?: return null
        if (body.prevSibling !is PsiWhiteSpace || body.prevSibling.prevSibling != function.equalsToken ||
            body.node.startsLine() || !PsiTreeUtil.isAncestor(body, this, true)
        ) {
            return null
        }
        val prefix = body.text.take(node.startOffset - body.node.startOffset)
        val suffix = body.text.drop(textRange.endOffset - body.node.startOffset)
        val indent = body.node.indent20
            .trimStart('\n')
            .length + 4
        return body.takeIf { '\n' !in prefix && '\n' !in suffix && width - body.node.column + 1 + indent <= limit }
    }

    // Solo se quitan las llaves en líneas propias si la única llamada estaba partida por su argumento.
    private fun KtValueArgumentList.simpleLambda(length: Int): KtLambdaExpression? {
        val call = parent as? KtCallExpression ?: return null
        val statement = (call.parent as? KtQualifiedExpression) ?: call
        val block = statement.parent as? KtBlockExpression ?: return null
        val literal = block.parent as? KtFunctionLiteral ?: return null
        val lambda = literal.parent as? KtLambdaExpression ?: return null
        val close = literal.rBrace ?: return null
        if (lambda.parent !is KtLambdaArgument || literal.arrow != null || call.isContentCall() ||
            block.text != statement.text || statement.textRange.endOffset != textRange.endOffset || lambda.hasComment()
        ) {
            return null
        }
        if (lambda.parents.any { it.isComposableScope() }) {
            return null
        }
        val prefix = statement.text.take(node.startOffset - statement.node.startOffset)
        val width = lambda.node.column - 1 + 4 + prefix.length + length + close.remainingLineLength()
        return lambda.takeIf { '\n' !in prefix && width <= limit }
    }

    private fun PsiElement.isComposableScope(): Boolean {
        val annotations = when (this) {
            is KtNamedFunction -> annotationEntries
            is KtAnnotatedExpression -> annotationEntries
            is KtProperty -> typeReference?.annotationEntries.orEmpty()
            else -> return false
        }
        return annotations.any { it.shortName?.asString() == "Composable" }
    }

    private fun KtBinaryExpression.joinOperator(emit: Emit) {
        val rhs = right ?: return
        val op = operationReference
        val before = op.node.startsLine()
        val after = rhs.node.startsLine()
        if ((!before && !after) || '\n' in rhs.text || hasComment()) {
            return
        }
        val prefix = if (before) op.prevSibling.node.column else op.node.column - 1
        val width = prefix + op.textLength + 1 + rhs.textLength + lineTail()
        if (width <= limit) {
            emit(op.textOffset, "Une el operador con su operando", true).ifAutocorrectAllowed {
                if (before) {
                    op.node.upsertWhitespaceBeforeMe(" ")
                }
                if (after) {
                    rhs.node.upsertWhitespaceBeforeMe(" ")
                }
            }
        }
    }

    // Si la expresión es toda la condición, reserva también el cierre «) {».
    private fun PsiElement.lineTail(): Int {
        val owner = parent.parent as? KtIfExpression
        val close = owner?.rightParenthesis
        val tail = remainingLineLength()
        return if (owner?.condition == this && close != null && close.node.startsLine()) {
            // Un comentario tras la condición puede ocupar más que el cierre del if.
            maxOf(tail, 1 + close.remainingLineLength())
        } else {
            tail
        }
    }

    private fun KtIfExpression.joinCondition(emit: Emit) {
        val open = leftParenthesis ?: return
        val close = rightParenthesis ?: return
        val test = condition ?: return
        val container = test.parent
        if (!container.node.startsLine() && !close.node.startsLine()) {
            return
        }
        if ('\n' in test.text || container.hasComment() || node.getChildren(null).any { it.psi is PsiComment }) {
            return
        }
        if (open.node.column - 1 + test.textLength + 2 + close.remainingLineLength() <= limit) {
            emit(open.textOffset, "Deja la condición corta en una línea", true).ifAutocorrectAllowed {
                container.removeSpaceBefore()
                close.removeSpaceBefore()
            }
        }
    }

    private fun PsiElement.removeSpaceBefore() {
        val space = prevSibling as? PsiWhiteSpace ?: return
        parent.node.removeChild(space.node)
    }

    private fun PsiElement.hasComment() = PsiTreeUtil.findChildOfType(this, PsiComment::class.java) != null
}
