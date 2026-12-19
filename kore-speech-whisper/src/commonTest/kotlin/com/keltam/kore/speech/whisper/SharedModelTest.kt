package com.keltam.kore.speech.whisper

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlin.test.fail

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class SharedModelTest {
    @Test
    fun givenUnaDescargaEnCurso_whenSeCancelaLaEspera_thenLaDescargaSigueYElModeloQuedaGuardado() = runTest {
        // Arrange
        val appScope = appScope()
        val downloaded = CompletableDeferred<Unit>()
        var downloads = 0
        val shared = SharedModel<String>(
            scope = appScope,
            prepare = { onProgress ->
                downloads++
                onProgress(ModelPreparation.Downloading(0.4f))
                downloaded.await()
                MODEL
            },
        )
        val progress = mutableListOf<ModelPreparation>()

        // Act
        val session = launch { shared.get(onPreparing = { value -> progress += value }) }
        runCurrent()
        session.cancel()
        runCurrent()
        downloaded.complete(Unit)
        runCurrent()
        val model = shared.get(onPreparing = { fail("El modelo ya estaba listo: no se prepara de nuevo") })

        // Assert
        assertEquals(MODEL, model)
        assertEquals(1, downloads)
        assertEquals(ModelPreparation.Downloading(0.4f), progress.last())
        appScope.cancel()
    }

    @Test
    fun givenUnaDescargaEnCurso_whenOtraSesionPideElModelo_thenSeEnganchaALaMismaDescargaYVeSuAvance() = runTest {
        // Arrange
        val appScope = appScope()
        val downloaded = CompletableDeferred<Unit>()
        var downloads = 0
        val shared = SharedModel<String>(
            scope = appScope,
            prepare = { onProgress ->
                downloads++
                onProgress(ModelPreparation.Downloading(0.4f))
                downloaded.await()
                MODEL
            },
        )
        val secondProgress = mutableListOf<ModelPreparation>()

        // Act
        val first = async { shared.get(onPreparing = {}) }
        runCurrent()
        val second = async { shared.get(onPreparing = { value -> secondProgress += value }) }
        runCurrent()
        downloaded.complete(Unit)

        // Assert
        assertEquals(MODEL, first.await())
        assertEquals(MODEL, second.await())
        assertEquals(1, downloads)
        assertEquals(listOf<ModelPreparation>(ModelPreparation.Downloading(0.4f)), secondProgress)
        appScope.cancel()
    }

    @Test
    fun givenQueLaDescargaFalla_whenSePideDeNuevo_thenLaVuelveAIntentar() = runTest {
        // Arrange
        val appScope = appScope()
        var attempts = 0
        val shared = SharedModel<String>(
            scope = appScope,
            prepare = { _ ->
                attempts++
                if (attempts == 1) {
                    throw IllegalStateException("La descarga se corto")
                }
                MODEL
            },
        )

        // Act
        val failure = assertFailsWith<IllegalStateException> { shared.get(onPreparing = {}) }
        val model = shared.get(onPreparing = {})

        // Assert
        assertTrue(failure.message.orEmpty().contains("se corto"))
        assertEquals(MODEL, model)
        assertEquals(2, attempts)
        appScope.cancel()
    }

    @Test
    fun givenDescargaYCargaSinPausa_whenSeObserva_thenEntregaElFinDeDescargaAntesDeCarga() = runTest {
        val appScope = appScope()
        val load = CompletableDeferred<Unit>()
        val shared = SharedModel(appScope) { report ->
            report(ModelPreparation.Downloading(1f))
            report(ModelPreparation.Loading(downloaded = true))
            load.await()
            MODEL
        }
        val first = mutableListOf<ModelPreparation>()
        val second = mutableListOf<ModelPreparation>()
        val waiting = async { shared.get { first += it } }
        runCurrent()
        val joinedWhileLoading = async { shared.get { second += it } }
        runCurrent()
        load.complete(Unit)

        assertEquals(MODEL, waiting.await())
        assertEquals(MODEL, joinedWhileLoading.await())
        val completed = listOf(ModelPreparation.Downloading(1f), ModelPreparation.Loading(downloaded = true))
        assertEquals(completed, first.takeLast(2))
        assertEquals(completed, second)
        appScope.cancel()
    }

    /** El scope de la app, en el reloj de la prueba. */
    private fun TestScope.appScope(): CoroutineScope =
        CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))

    private companion object {
        const val MODEL = "modelo"
    }
}
