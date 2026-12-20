package com.keltam.kore.sync

import com.keltam.kore.KoreInternalApi
import org.koin.core.module.Module
import org.koin.dsl.module

/** Registers one set of queues per Koin container. */
@KoreInternalApi
public val koreSyncModule: Module = module {
    single { CallQueues() }
}
