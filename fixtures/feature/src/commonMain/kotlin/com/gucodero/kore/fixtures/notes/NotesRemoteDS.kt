package com.gucodero.kore.fixtures.notes

import com.gucodero.kore.RemoteDS
import com.gucodero.kore.networking.Get
import com.gucodero.kore.networking.NetworkOutput

/** Usa el cliente HTTP por defecto que registra la app. */
@RemoteDS
public interface NotesRemoteDS {
    @Get("notes")
    public suspend fun notes(): NetworkOutput<Note>
}
