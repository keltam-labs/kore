package com.keltam.kore.handler

import kotlinx.coroutines.flow.MutableStateFlow
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LoaderHandlerTest {
    @Test
    fun givenLoader_whenIsLoadingSet_thenFlowEmitsIt() {
        val handler = loaderHandler()

        handler.isLoading = true

        assertTrue(actual = handler.isLoadingFlow.value)
        handler.isLoading = false
        assertFalse(actual = handler.isLoadingFlow.value)
    }

    @Test
    fun givenLoader_whenReadingItsFlow_thenCannotBeWrittenFromOutside() {
        val handler = loaderHandler()

        assertFalse(actual = handler.isLoadingFlow is MutableStateFlow<*>)
    }
}
