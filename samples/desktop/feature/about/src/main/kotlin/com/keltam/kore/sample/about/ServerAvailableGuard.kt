package com.keltam.kore.sample.about

import com.keltam.kore.navigation.Guard
import com.keltam.kore.navigation.GuardResult
import com.keltam.kore.navigation.KoreGuard
import com.keltam.kore.output.Output
import com.keltam.kore.sample.network.StatusRemoteDS
import com.keltam.kore.sample.notes.NotesRoute
import com.keltam.kore.sample.notes.ServerAvailable

@KoreGuard(key = ServerAvailable::class)
internal class ServerAvailableGuard(
    private val status: StatusRemoteDS,
) : Guard {
    override suspend fun check(route: Any): GuardResult = when (status.status()) {
        is Output.Success -> GuardResult.Allow
        is Output.Failure -> GuardResult.Redirect(route = NotesRoute)
    }
}
