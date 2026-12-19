package com.keltam.kore.compiler

import com.keltam.kore.compiler.model.LayerNames
import com.keltam.kore.compiler.model.UseCaseType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LayerNamesTest {
    @Test
    fun givenLayerNames_whenValidated_thenUseTheExpectedSuffixes() {
        assertEquals("SaveAddress", LayerNames.useCaseBase("SaveAddressUC"))
        assertEquals("SaveAddressParams", LayerNames.params("SaveAddress"))
        assertEquals("SaveAddressResult", LayerNames.result("SaveAddress"))
        assertNull(LayerNames.useCaseBase("UC"))
        assertNull(LayerNames.useCaseBase("SaveAddress"))
        assertEquals("ProductRepository", LayerNames.repositoryInterface("ProductRepositoryImpl"))
        assertNull(LayerNames.repositoryInterface("ProductRepoImpl"))
        assertTrue(LayerNames.isDataSourceAnnotation("BluetoothDS"))
        assertFalse(LayerNames.isDataSourceAnnotation("Bluetooth"))
        assertTrue(LayerNames.matchesDataSource("PrinterBluetoothDS", "BluetoothDS"))
        assertFalse(LayerNames.matchesDataSource("PrinterRemoteDS", "BluetoothDS"))
    }

    @Test
    fun givenWrappedReturnTypes_whenSearched_thenFindsClassesFromThePackageAtAnyDepth() {
        val result = UseCaseType("SaveAddressResult", "app.address")
        val nested = UseCaseType(
            "Error",
            "app.address",
            enclosingClasses = listOf("app.address.SaveAddressUC"),
        )
        val foreign = UseCaseType("Location", "app.common")
        val kotlinResult = UseCaseType(
            "Result",
            "kotlin",
            arguments = listOf(result),
        )
        val list = UseCaseType(
            "List",
            "kotlin.collections",
            arguments = listOf(result, nested, foreign),
        )
        val flow = UseCaseType(
            "Flow",
            "kotlinx.coroutines.flow",
            arguments = listOf(list),
        )

        assertEquals(setOf("SaveAddressResult"), kotlinResult.ownClasses("app.address", "app.address.SaveAddressUC"))
        assertEquals(setOf("SaveAddressResult"), flow.ownClasses("app.address", "app.address.SaveAddressUC"))
        assertNull(flow.ownClass("app.address", "app.address.SaveAddressUC"))
        assertNull(nested.ownClass("app.address", "app.address.SaveAddressUC"))
    }
}
