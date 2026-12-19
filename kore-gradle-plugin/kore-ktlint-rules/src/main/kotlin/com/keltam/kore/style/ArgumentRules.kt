package com.keltam.kore.style

import com.pinterest.ktlint.rule.engine.core.api.column
import com.pinterest.ktlint.rule.engine.core.api.editorconfig.EditorConfig
import com.pinterest.ktlint.rule.engine.core.api.editorconfig.MAX_LINE_LENGTH_PROPERTY
import com.pinterest.ktlint.rule.engine.core.api.ifAutocorrectAllowed
import com.pinterest.ktlint.rule.engine.core.api.indent20
import com.pinterest.ktlint.rule.engine.core.api.upsertWhitespaceBeforeMe
import org.jetbrains.kotlin.com.intellij.lang.ASTNode
import org.jetbrains.kotlin.com.intellij.psi.PsiComment
import org.jetbrains.kotlin.com.intellij.psi.impl.source.tree.LeafPsiElement
import org.jetbrains.kotlin.lexer.KtTokens
import org.jetbrains.kotlin.psi.KtCallExpression
import org.jetbrains.kotlin.psi.KtDotQualifiedExpression
import org.jetbrains.kotlin.psi.KtExpression
import org.jetbrains.kotlin.psi.KtNameReferenceExpression
import org.jetbrains.kotlin.psi.KtValueArgument
import org.jetbrains.kotlin.psi.KtValueArgumentList

internal class NamedArgumentWrappingRule : KoreRule("named-argument-wrapping", setOf(MAX_LINE_LENGTH_PROPERTY)) {
    private var maxLineLength = 0

    override fun beforeFirstNode(editorConfig: EditorConfig) {
        maxLineLength = editorConfig[MAX_LINE_LENGTH_PROPERTY]
    }

    override fun beforeVisitChildNodes(
        node: ASTNode,
        emit: Emit,
    ) {
        val list = node.psi as? KtValueArgumentList ?: return
        val args = list.arguments
        if (args.none { it.isNamed() }) {
            return
        }
        if (args.size > 1) {
            list.wrap(emit)
            return
        }

        val arg = args.single()
        val close = list.rightParenthesis ?: return
        if (arg
                .getArgumentExpression()
                .isModifierChain() ||
            '\n' in arg.text ||
            node
                .getChildren(null)
                .any { it.psi is PsiComment }
        ) {
            return
        }
        val width = node.column - 1 + arg.textLength + 2 + close.remainingLineLength()
        if (width > maxLineLength) {
            list.wrap(emit)
        }
    }
}

internal class ModifierChainArgumentRule : KoreRule("modifier-chain-argument") {
    override fun beforeVisitChildNodes(
        node: ASTNode,
        emit: Emit,
    ) {
        val chain = node.psi as? KtDotQualifiedExpression ?: return
        if (!chain.isModifierChain()) {
            return
        }
        val argument = chain.parent as? KtValueArgument
        (argument?.parent as? KtValueArgumentList)?.wrap(emit)
        val indent = node.indent20
        var receiver: KtExpression = chain
        while (receiver is KtDotQualifiedExpression) {
            val dot = receiver.operationTokenNode
            if (receiver.selectorExpression is KtCallExpression && !dot.startsLine()) {
                emit(dot.startOffset, "Cada llamada de Modifier va en su línea", true).ifAutocorrectAllowed {
                    dot.upsertWhitespaceBeforeMe("$indent    ")
                }
            }
            receiver = receiver.receiverExpression
        }
    }
}

internal fun KtExpression?.isModifierChain(): Boolean {
    var receiver = this
    var calls = 0
    while (receiver is KtDotQualifiedExpression) {
        if (receiver.selectorExpression is KtCallExpression) {
            calls++
        }
        receiver = receiver.receiverExpression
    }
    val name = (receiver as? KtNameReferenceExpression)?.getReferencedName()
    return calls >= 2 && (name == "Modifier" || name == "modifier")
}

private fun KtValueArgumentList.wrap(emit: Emit) {
    val close = rightParenthesis ?: return
    val args = arguments
    val missingBreaks = args.filterNot {
        it.node
            .startsLine()
    }
    if (missingBreaks.isEmpty() && close.node
            .startsLine() && trailingComma != null
    ) {
        return
    }
    emit(node.startOffset, "Separa los argumentos por líneas y agrega la coma final", true).ifAutocorrectAllowed {
        val indent = node.indent20
        missingBreaks.forEach {
            it.node
                .upsertWhitespaceBeforeMe("$indent    ")
        }
        if (trailingComma == null) {
            node.addChild(
                LeafPsiElement(KtTokens.COMMA, ","),
                args
                    .last()
                    .node.treeNext,
            )
        }
        if (!close.node
                .startsLine()
        ) {
            close.node
                .upsertWhitespaceBeforeMe(indent)
        }
    }
}
