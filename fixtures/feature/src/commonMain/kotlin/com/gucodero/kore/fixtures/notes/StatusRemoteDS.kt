package com.gucodero.kore.fixtures.notes

import com.gucodero.kore.RemoteDS
import com.gucodero.kore.networking.Get
import com.gucodero.kore.networking.NetworkOutput
import com.gucodero.kore.networking.Url

public const val STATUS_CLIENT: String = "status"

@RemoteDS(client = STATUS_CLIENT)
public interface StatusRemoteDS {
    @Get
    public suspend fun status(@Url endpoint: String): NetworkOutput<String>
}
