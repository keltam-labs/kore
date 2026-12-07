package com.gucodero.kore.sample.about

import com.gucodero.kore.navigation.Guard
import com.gucodero.kore.navigation.GuardResult
import com.gucodero.kore.navigation.KoreGuard
import com.gucodero.kore.sample.network.StatusApi
import com.gucodero.kore.sample.notes.NotesRoute
import com.gucodero.kore.sample.notes.ServerAvailable
import kotlinx.coroutines.CancellationException

@KoreGuard(ServerAvailable::class)
internal class ServerAvailableGuard(private val status: StatusApi) : Guard {
    override suspend fun check(route: Any): GuardResult = try {
        status.status()
        GuardResult.Allow
    } catch (error: CancellationException) {
        throw error
    } catch (_: Exception) {
        GuardResult.Redirect(NotesRoute)
    }
}
