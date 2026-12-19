package com.keltam.kore.fixtures.notes

import com.keltam.kore.RemoteDS
import com.keltam.kore.networking.Get
import com.keltam.kore.networking.NetworkOutput
import com.keltam.kore.networking.Url

public const val STATUS_CLIENT: String = "status"

@RemoteDS(client = STATUS_CLIENT)
public interface StatusRemoteDS {
    @Get
    public suspend fun status(
        @Url endpoint: String,
    ): NetworkOutput<String>
}
