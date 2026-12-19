package com.keltam.kore.compiler

import com.keltam.kore.compiler.model.IntentCoverage
import com.keltam.kore.compiler.model.IntentNode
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
        name = "Intent",
        children = listOf(
            IntentNode(name = "Load"),
            IntentNode(
                name = "Item",
                children = listOf(IntentNode(name = "Open"), IntentNode(name = "Delete")),
            ),
            IntentNode(name = "Retry"),
        ),
    )

    @Test
    fun givenOneActionPerLeaf_whenChecked_thenComplete() {
        val coverage = IntentCoverage.of(
            root = tree,
            handled = setOf("Load", "Open", "Delete", "Retry"),
        )

        assertTrue(actual = coverage.isComplete)
    }

    @Test
    fun givenActionOnIntermediateSealed_whenChecked_thenCoversItsSubtypes() {
        val coverage = IntentCoverage.of(
            root = tree,
            handled = setOf("Load", "Item", "Retry"),
        )

        assertTrue(actual = coverage.isComplete)
    }

    @Test
    fun givenActionOnRoot_whenChecked_thenCoversEverything() {
        assertTrue(
            actual = IntentCoverage
                .of(
                    root = tree,
                    handled = setOf(element = "Intent"),
                ).isComplete,
        )
    }

    @Test
    fun givenLeavesWithoutAction_whenChecked_thenReportsEachOneInOrder() {
        val coverage = IntentCoverage.of(
            root = tree,
            handled = setOf(element = "Open"),
        )

        assertEquals(
            expected = listOf("Load", "Delete", "Retry"),
            actual = coverage.uncovered,
        )
        assertEquals(
            expected = emptyList(),
            actual = coverage.redundant,
        )
    }

    @Test
    fun givenActionOnSubtypeOfCoveredSealed_whenChecked_thenReportsItAsRedundant() {
        val coverage = IntentCoverage.of(
            root = tree,
            handled = setOf("Load", "Item", "Delete", "Retry"),
        )

        assertEquals(
            expected = emptyList(),
            actual = coverage.uncovered,
        )
        assertEquals(
            expected = listOf(element = "Delete"),
            actual = coverage.redundant,
        )
    }

    @Test
    fun givenRootWithoutSubtypes_whenChecked_thenNeedsNoAction() {
        assertTrue(
            actual = IntentCoverage
                .of(
                    root = IntentNode(name = "Intent"),
                    handled = emptySet(),
                ).isComplete,
        )
    }

    @Test
    fun givenTree_whenPreOrder_thenEachSealedComesBeforeItsSubtypes() {
        assertEquals(
            expected = listOf("Intent", "Load", "Item", "Open", "Delete", "Retry"),
            actual = tree.preOrder(),
        )
    }
}
