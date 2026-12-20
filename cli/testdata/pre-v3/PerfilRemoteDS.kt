@file:Suppress("ktlint:standard:package-name")

package com.ejemplo.notas.features.mi_perfil.data.api

import com.ejemplo.notas.features.mi_perfil.domain.model.Perfil
import com.keltam.kore.RemoteDS
import com.keltam.kore.networking.Get
import com.keltam.kore.networking.NetworkOutput

// kore:test api
@RemoteDS
interface PerfilRemoteDS {
    @Get(path = "items")
    suspend fun items(): NetworkOutput<List<Perfil>>
}
