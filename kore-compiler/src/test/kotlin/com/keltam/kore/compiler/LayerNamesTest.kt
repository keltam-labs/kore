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
        assertEquals(
            expected = "SaveAddress",
            actual = LayerNames.useCaseBase(name = "SaveAddressUC"),
        )
        assertEquals(
            expected = "SaveAddressParams",
            actual = LayerNames.params(base = "SaveAddress"),
        )
        assertEquals(
            expected = "SaveAddressResult",
            actual = LayerNames.result(base = "SaveAddress"),
        )
        assertNull(actual = LayerNames.useCaseBase(name = "UC"))
        assertNull(actual = LayerNames.useCaseBase(name = "SaveAddress"))
        assertEquals(
            expected = "ProductRepository",
            actual = LayerNames.repositoryInterface(name = "ProductRepositoryImpl"),
        )
        assertNull(actual = LayerNames.repositoryInterface(name = "ProductRepoImpl"))
        assertTrue(actual = LayerNames.isDataSourceAnnotation(name = "BluetoothDS"))
        assertFalse(actual = LayerNames.isDataSourceAnnotation(name = "Bluetooth"))
        assertTrue(
            actual = LayerNames.matchesDataSource(
                name = "PrinterBluetoothDS",
                annotation = "BluetoothDS",
            ),
        )
        assertFalse(
            actual = LayerNames.matchesDataSource(
                name = "PrinterRemoteDS",
                annotation = "BluetoothDS",
            ),
        )
    }

    @Test
    fun givenWrappedReturnTypes_whenSearched_thenFindsClassesFromThePackageAtAnyDepth() {
        val result = UseCaseType(
            className = "SaveAddressResult",
            packageName = "app.address",
        )
        val nested = UseCaseType(
            className = "Error",
            packageName = "app.address",
            enclosingClasses = listOf(element = "app.address.SaveAddressUC"),
        )
        val foreign = UseCaseType(
            className = "Location",
            packageName = "app.common",
        )
        val kotlinResult = UseCaseType(
            className = "Result",
            packageName = "kotlin",
            arguments = listOf(element = result),
        )
        val list = UseCaseType(
            className = "List",
            packageName = "kotlin.collections",
            arguments = listOf(result, nested, foreign),
        )
        val flow = UseCaseType(
            className = "Flow",
            packageName = "kotlinx.coroutines.flow",
            arguments = listOf(element = list),
        )

        assertEquals(
            expected = setOf(element = "SaveAddressResult"),
            actual = kotlinResult.ownClasses(
                packageName = "app.address",
                useCase = "app.address.SaveAddressUC",
            ),
        )
        assertEquals(
            expected = setOf(element = "SaveAddressResult"),
            actual = flow.ownClasses(
                packageName = "app.address",
                useCase = "app.address.SaveAddressUC",
            ),
        )
        assertNull(
            actual = flow.ownClass(
                packageName = "app.address",
                useCase = "app.address.SaveAddressUC",
            ),
        )
        assertNull(
            actual = nested.ownClass(
                packageName = "app.address",
                useCase = "app.address.SaveAddressUC",
            ),
        )
    }
}
