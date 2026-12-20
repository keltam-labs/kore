package com.keltam.kore.style

import com.pinterest.ktlint.cli.ruleset.core.api.RuleSetProviderV3
import com.pinterest.ktlint.rule.engine.core.api.AutocorrectDecision
import com.pinterest.ktlint.rule.engine.core.api.Rule
import com.pinterest.ktlint.rule.engine.core.api.RuleAutocorrectApproveHandler
import com.pinterest.ktlint.rule.engine.core.api.RuleId
import com.pinterest.ktlint.rule.engine.core.api.RuleProvider
import com.pinterest.ktlint.rule.engine.core.api.RuleSetId
import com.pinterest.ktlint.rule.engine.core.api.editorconfig.EditorConfig
import com.pinterest.ktlint.rule.engine.core.api.editorconfig.EditorConfigProperty
import com.pinterest.ktlint.ruleset.standard.rules.ChainMethodContinuationRule
import com.pinterest.ktlint.ruleset.standard.rules.IndentationRule
import org.jetbrains.kotlin.com.intellij.lang.ASTNode
import org.jetbrains.kotlin.com.intellij.psi.PsiElement
import org.jetbrains.kotlin.com.intellij.psi.PsiWhiteSpace
import org.jetbrains.kotlin.com.intellij.psi.util.PsiTreeUtil
import org.jetbrains.kotlin.lexer.KtTokens
import org.jetbrains.kotlin.psi.KtDotQualifiedExpression
import org.jetbrains.kotlin.psi.KtSuperTypeList

class KoreRuleSetProvider : RuleSetProviderV3(RuleSetId("kore")) {
    override fun getRuleProviders() = setOf(
        RuleProvider {
            ShortExpressionRule()
        },
        RuleProvider {
            NamedArgumentWrappingRule()
        },
        RuleProvider {
            ModifierChainArgumentRule()
        },
        RuleProvider {
            IfStatementBracesRule()
        },
        RuleProvider {
            KoreIndentRule()
        },
        RuleProvider {
            KoreChainRule()
        },
        RuleProvider {
            ComposableContentBlockRule()
        },
    )
}

internal typealias Emit = (Int, String, Boolean) -> AutocorrectDecision

internal abstract class KoreRule(
    name: String,
    properties: Set<EditorConfigProperty<*>> = emptySet(),
) : Rule(
    RuleId("kore:$name"),
    About(maintainer = "Kore"),
    usesEditorConfigProperties = properties,
),
    RuleAutocorrectApproveHandler

internal fun ASTNode.startsLine(): Boolean = treePrev?.psi is PsiWhiteSpace && '\n' in treePrev.text

// Cuenta también lo que sigue al cierre, por ejemplo «) {» o el resto de una llamada exterior.
internal fun PsiElement.remainingLineLength(): Int {
    var length = 0
    var leaf = PsiTreeUtil.nextLeaf(this)
    while (leaf != null) {
        val text = leaf.text
        length += text
            .substringBefore('\n')
            .length
        if ('\n' in text) {
            break
        }
        leaf = PsiTreeUtil.nextLeaf(leaf)
    }
    return length
}

internal abstract class FilteredStandardRule<T>(
    private val delegate: T,
) : Rule(
    RuleId("kore:${delegate.ruleId.value.substringAfter(':')}"),
    delegate.about,
    delegate.visitorModifiers,
    delegate.usesEditorConfigProperties,
),
    RuleAutocorrectApproveHandler where T : Rule, T : RuleAutocorrectApproveHandler {
    protected abstract fun skip(node: ASTNode): Boolean

    override fun beforeFirstNode(editorConfig: EditorConfig) = delegate.beforeFirstNode(editorConfig)

    override fun beforeVisitChildNodes(
        node: ASTNode,
        emit: Emit,
    ) {
        if (!skip(node)) {
            delegate.beforeVisitChildNodes(node, emit)
        }
    }

    override fun afterVisitChildNodes(
        node: ASTNode,
        emit: Emit,
    ) {
        if (!skip(node)) {
            delegate.afterVisitChildNodes(node, emit)
        }
    }

    override fun afterLastNode() = delegate.afterLastNode()
}

// Evita el nivel adicional del supertipo sin omitir sus hijos, que incluyen los argumentos.
internal class KoreIndentRule : FilteredStandardRule<IndentationRule>(IndentationRule()) {
    override fun skip(node: ASTNode) = node.psi is KtSuperTypeList
}

// E12 conserva el salto incluso después del cierre de un bloque o de una lista de argumentos.
internal class KoreChainRule : FilteredStandardRule<ChainMethodContinuationRule>(ChainMethodContinuationRule()) {
    override fun skip(node: ASTNode): Boolean {
        if (node.elementType != KtTokens.DOT) {
            return false
        }
        var chain = node.treeParent.psi as? KtDotQualifiedExpression ?: return false
        while (true) {
            val parent = chain.parent as? KtDotQualifiedExpression ?: break
            chain = parent
        }
        return chain.isModifierChain()
    }
}
