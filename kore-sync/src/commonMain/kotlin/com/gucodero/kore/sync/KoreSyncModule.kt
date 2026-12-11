package com.gucodero.kore.sync

import com.gucodero.kore.KoreInternalApi
import org.koin.core.module.Module
import org.koin.dsl.module

/** Registra una instancia de las colas por contenedor de Koin. */
@KoreInternalApi
public val koreSyncModule: Module = module {
    single { CallQueues() }
}
