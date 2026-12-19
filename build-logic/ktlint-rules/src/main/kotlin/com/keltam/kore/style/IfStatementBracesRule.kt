package com.keltam.kore.style

import com.pinterest.ktlint.rule.engine.core.api.ifAutocorrectAllowed
import com.pinterest.ktlint.rule.engine.core.api.indent20
import com.pinterest.ktlint.rule.engine.core.api.upsertWhitespaceBeforeMe
import org.jetbrains.kotlin.com.intellij.lang.ASTNode
import org.jetbrains.kotlin.com.intellij.psi.PsiElement
import org.jetbrains.kotlin.psi.KtBlockExpression
import org.jetbrains.kotlin.psi.KtCatchClause
import org.jetbrains.kotlin.psi.KtContainerNodeForControlStructureBody
import org.jetbrains.kotlin.psi.KtFunctionLiteral
import org.jetbrains.kotlin.psi.KtIfExpression
import org.jetbrains.kotlin.psi.KtLoopExpression
import org.jetbrains.kotlin.psi.KtPsiFactory
import org.jetbrains.kotlin.psi.KtTryExpression
import org.jetbrains.kotlin.psi.KtWhenEntry

internal class IfStatementBracesRule : KoreRule("if-statement-braces") {
    override fun beforeVisitChildNodes(
        node: ASTNode,
        emit: Emit,
    ) {
        val statement = node.psi as? KtIfExpression ?: return
        if (statement.`else` != null && !statement.isStatement()) {
            return
        }
        val branches = listOfNotNull(
            statement.then,
            statement.`else`
                ?.takeUnless { it is KtIfExpression },
        )
        for (branch in branches) {
            if (branch is KtBlockExpression) {
                continue
            }
            emit(branch.textOffset, "La rama del if necesita llaves", true).ifAutocorrectAllowed {
                val indent = node.indent20
                val block = KtPsiFactory(statement.project).createBlock("${indent.trimStart('\n')}    ${branch.text}")
                block.rBrace
                    ?.node
                    ?.upsertWhitespaceBeforeMe(indent)
                branch.node.treeParent
                    .replaceChild(branch.node, block.node)
            }
        }
    }

    // El último valor de una lambda, un when o un try puede ser el resultado de una expresión.
    private fun PsiElement.isStatement(): Boolean = when (val owner = parent) {
        is KtBlockExpression -> {
            when {
                owner.statements
                    .lastOrNull() != this -> {
                    true
                }

                owner.parent is KtFunctionLiteral -> {
                    false
                }

                owner.parent is KtTryExpression -> {
                    owner.parent
                        .isStatement()
                }

                owner.parent is KtCatchClause -> {
                    owner.parent.parent
                        .isStatement()
                }

                owner.parent is KtWhenEntry || owner.parent is KtContainerNodeForControlStructureBody -> {
                    owner.isStatement()
                }

                else -> {
                    true
                }
            }
        }

        is KtContainerNodeForControlStructureBody -> {
            owner.parent is KtLoopExpression || owner.parent
                .isStatement()
        }

        is KtWhenEntry -> {
            owner.parent
                .isStatement()
        }

        else -> {
            false
        }
    }
}
