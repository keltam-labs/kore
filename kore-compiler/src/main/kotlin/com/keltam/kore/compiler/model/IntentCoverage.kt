package com.keltam.kore.compiler.model

/**
 * An intent in a ViewModel's sealed hierarchy. Sealed nodes have [children]. All other nodes are leaves. [name] is
 * the fully qualified name.
 */
internal data class IntentNode(
    val name: String,
    val children: List<IntentNode> = emptyList(),
) {
    /** This intent and its descendants in generated `when` order, with each sealed type before its subtypes. */
    fun preOrder(): List<String> = listOf(element = name) + children.flatMap { it.preOrder() }
}

/**
 * Checks whether the ViewModel's actions cover its sealed intent hierarchy. Each intent needs its own handler or one
 * on an enclosing sealed type.
 * - [uncovered] lists unhandled intents that would make the generated `when` non-exhaustive.
 * - [redundant] lists actions shadowed by a handler on an enclosing sealed type.
 */
internal data class IntentCoverage(
    val uncovered: List<String>,
    val redundant: List<String>,
) {
    val isComplete: Boolean get() = uncovered.isEmpty() && redundant.isEmpty()

    companion object {
        /**
         * Walks the hierarchy from [root] using the intents with an action in [handled]. A screen whose [root] has
         * no subtypes needs no actions and generates an empty dispatch body.
         */
        fun of(
            root: IntentNode,
            handled: Set<String>,
        ): IntentCoverage {
            if (root.children.isEmpty()) {
                return IntentCoverage(
                    uncovered = emptyList(),
                    redundant = emptyList(),
                )
            }
            val uncovered = mutableListOf<String>()
            val redundant = mutableListOf<String>()

            fun visit(
                node: IntentNode,
                coveredByAncestor: Boolean,
            ) {
                val ownAction = node.name in handled
                if (ownAction && coveredByAncestor) {
                    redundant += node.name
                }
                val covered = ownAction || coveredByAncestor
                if (node.children.isEmpty()) {
                    if (!covered) {
                        uncovered += node.name
                    }
                    return
                }
                node.children.forEach {
                    visit(
                        node = it,
                        coveredByAncestor = covered,
                    )
                }
            }

            visit(
                node = root,
                coveredByAncestor = false,
            )
            return IntentCoverage(
                uncovered = uncovered,
                redundant = redundant,
            )
        }
    }
}
