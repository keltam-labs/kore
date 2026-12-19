package com.keltam.kore.compiler.model

/**
 * Un intent dentro de la jerarquía sealed de un ViewModel. Un sealed tiene [children]; el resto es una hoja. [name] es
 * su nombre calificado.
 */
internal data class IntentNode(
    val name: String,
    val children: List<IntentNode> = emptyList(),
) {
    /** Este intent y los de debajo, cada sealed antes que sus subtipos: el orden de las ramas del `when` generado. */
    fun preOrder(): List<String> = listOf(element = name) + children.flatMap { it.preOrder() }
}

/**
 * Si las `@Action` de un ViewModel cubren su intent. El `when` generado es sobre un sealed, así que cada intent tiene
 * que tener quien lo atienda: una `@Action` propia o la de un sealed que lo contenga.
 *
 * - [uncovered]: intents que nadie atiende (el `when` no sería exhaustivo).
 * - [redundant]: `@Action` de un intent que ya atiende la de un sealed que lo contiene (su rama nunca se alcanzaría).
 */
internal data class IntentCoverage(
    val uncovered: List<String>,
    val redundant: List<String>,
) {
    val isComplete: Boolean get() = uncovered.isEmpty() && redundant.isEmpty()

    companion object {
        /**
         * Recorre la jerarquía de [root] con los intents que tienen `@Action` ([handled]). Un [root] sin subtipos (una
         * pantalla que no manda intents) no pide ninguna `@Action`: no hay intent que atender y el `when` generado
         * queda vacío.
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
