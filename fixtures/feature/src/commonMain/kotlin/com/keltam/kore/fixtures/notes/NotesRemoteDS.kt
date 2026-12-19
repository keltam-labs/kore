package com.keltam.kore.fixtures.notes

import com.keltam.kore.RemoteDS
import com.keltam.kore.networking.Get
import com.keltam.kore.networking.NetworkOutput

/** Usa el cliente HTTP por defecto que registra la app. */
@RemoteDS
public interface NotesRemoteDS {
    @Get(path = "notes")
    public suspend fun notes(): NetworkOutput<Note>
}
