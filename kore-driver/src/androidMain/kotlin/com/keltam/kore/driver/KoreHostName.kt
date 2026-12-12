package com.keltam.kore.driver

import com.keltam.kore.navigation.KoreHostKey

internal actual fun KoreHostKey.qualifiedHostName(): String? = this::class.qualifiedName
