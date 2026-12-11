package com.gucodero.kore.sample.about

import com.gucodero.kore.navigation.Guard
import com.gucodero.kore.navigation.GuardResult
import com.gucodero.kore.navigation.KoreGuard
import com.gucodero.kore.sample.network.StatusRemoteDS
import com.gucodero.kore.sample.notes.NotesRoute
import com.gucodero.kore.sample.notes.ServerAvailable
import com.gucodero.kore.output.Output

@KoreGuard(ServerAvailable::class)
internal class ServerAvailableGuard(private val status: StatusRemoteDS) : Guard {
    override suspend fun check(route: Any): GuardResult = when (status.status()) {
        is Output.Success -> GuardResult.Allow
        is Output.Failure -> GuardResult.Redirect(NotesRoute)
    }
}
