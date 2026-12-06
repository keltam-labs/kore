package com.gucodero.kore.compiler

import com.gucodero.kore.compiler.model.IntentCoverage
import com.gucodero.kore.compiler.model.IntentNode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class IntentCoverageTest {

    // Intent
    // ├── Load
    // ├── Item (sealed)
    // │   ├── Open
    // │   └── Delete
    // └── Retry
    private val tree = IntentNode(
        "Intent",
        listOf(
            IntentNode("Load"),
            IntentNode("Item", listOf(IntentNode("Open"), IntentNode("Delete"))),
            IntentNode("Retry"),
        ),
    )

    @Test
    fun givenOneActionPerLeaf_whenChecked_thenComplete() {
        val coverage = IntentCoverage.of(tree, setOf("Load", "Open", "Delete", "Retry"))

        assertTrue(coverage.isComplete)
    }

    @Test
    fun givenActionOnIntermediateSealed_whenChecked_thenCoversItsSubtypes() {
        val coverage = IntentCoverage.of(tree, setOf("Load", "Item", "Retry"))

        assertTrue(coverage.isComplete)
    }

    @Test
    fun givenActionOnRoot_whenChecked_thenCoversEverything() {
        assertTrue(IntentCoverage.of(tree, setOf("Intent")).isComplete)
    }

    @Test
    fun givenLeavesWithoutAction_whenChecked_thenReportsEachOneInOrder() {
        val coverage = IntentCoverage.of(tree, setOf("Open"))

        assertEquals(listOf("Load", "Delete", "Retry"), coverage.uncovered)
        assertEquals(emptyList(), coverage.redundant)
    }

    @Test
    fun givenActionOnSubtypeOfCoveredSealed_whenChecked_thenReportsItAsRedundant() {
        val coverage = IntentCoverage.of(tree, setOf("Load", "Item", "Delete", "Retry"))

        assertEquals(emptyList(), coverage.uncovered)
        assertEquals(listOf("Delete"), coverage.redundant)
    }

    @Test
    fun givenRootWithoutSubtypes_whenChecked_thenNeedsNoAction() {
        assertTrue(IntentCoverage.of(IntentNode("Intent"), emptySet()).isComplete)
    }

    @Test
    fun givenTree_whenPreOrder_thenEachSealedComesBeforeItsSubtypes() {
        assertEquals(listOf("Intent", "Load", "Item", "Open", "Delete", "Retry"), tree.preOrder())
    }
}
