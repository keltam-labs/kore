package com.keltam.kore.fixtures.notes

import com.keltam.kore.RemoteDS
import com.keltam.kore.networking.Get
import com.keltam.kore.networking.NetworkOutput

/** Uses the default HTTP client registered by the app. */
@RemoteDS
public interface NotesRemoteDS {
    @Get(path = "notes")
    public suspend fun notes(): NetworkOutput<Note>
}
