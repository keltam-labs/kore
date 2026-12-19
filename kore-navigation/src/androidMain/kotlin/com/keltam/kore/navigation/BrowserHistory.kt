package com.keltam.kore.navigation

import androidx.navigation.NavController

internal actual suspend fun bindKoreBrowserHistory(
    controller: NavController,
    router: KoreHostRouter,
): Unit = Unit

internal actual val browserInitialUrl: (() -> String)? = null
