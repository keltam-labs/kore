package com.gucodero.kore.driver

import com.gucodero.kore.navigation.KoreHostKey

internal actual fun KoreHostKey.qualifiedHostName(): String? = this::class.qualifiedName
