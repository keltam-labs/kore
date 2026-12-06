package com.gucodero.kore.gradle

import org.gradle.api.provider.Property

abstract class KoreExtension {
    abstract val packageName: Property<String>

    internal var isApp = false
        private set
    internal var withCompose = false
        private set
    internal var withKtorfit = false
        private set
    internal var withTesting = false
        private set
    internal val excludedIds = linkedSetOf<String>()

    fun app() {
        isApp = true
    }

    fun exclude(vararg ids: String) {
        excludedIds.addAll(ids)
    }

    fun compose() {
        withCompose = true
    }

    fun ktorfit() {
        withKtorfit = true
    }

    fun testing() {
        withTesting = true
    }
}
