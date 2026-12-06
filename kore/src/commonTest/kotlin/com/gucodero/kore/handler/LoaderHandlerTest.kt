package com.gucodero.kore.handler

import kotlinx.coroutines.flow.MutableStateFlow
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LoaderHandlerTest {

    @Test
    fun givenLoader_whenIsLoadingSet_thenFlowEmitsIt() {
        val handler = loaderHandler()

        handler.isLoading = true

        assertTrue(handler.isLoadingFlow.value)
        handler.isLoading = false
        assertFalse(handler.isLoadingFlow.value)
    }

    @Test
    fun givenLoader_whenReadingItsFlow_thenCannotBeWrittenFromOutside() {
        val handler = loaderHandler()

        assertFalse(handler.isLoadingFlow is MutableStateFlow<*>)
    }
}
