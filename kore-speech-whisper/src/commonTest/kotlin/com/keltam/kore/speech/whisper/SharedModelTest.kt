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
                onProgress(ModelPreparation.Downloading(progress = 0.4f))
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
        downloaded.complete(value = Unit)
        runCurrent()
        val model = shared.get(onPreparing = { fail(message = "El modelo ya estaba listo: no se prepara de nuevo") })

        // Assert
        assertEquals(
            expected = MODEL,
            actual = model,
        )
        assertEquals(
            expected = 1,
            actual = downloads,
        )
        assertEquals(
            expected = ModelPreparation.Downloading(progress = 0.4f),
            actual = progress.last(),
        )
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
                onProgress(ModelPreparation.Downloading(progress = 0.4f))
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
        downloaded.complete(value = Unit)

        // Assert
        assertEquals(
            expected = MODEL,
            actual = first.await(),
        )
        assertEquals(
            expected = MODEL,
            actual = second.await(),
        )
        assertEquals(
            expected = 1,
            actual = downloads,
        )
        assertEquals(
            expected = listOf<ModelPreparation>(element = ModelPreparation.Downloading(progress = 0.4f)),
            actual = secondProgress,
        )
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
        assertTrue(actual = failure.message.orEmpty().contains(other = "se corto"))
        assertEquals(
            expected = MODEL,
            actual = model,
        )
        assertEquals(
            expected = 2,
            actual = attempts,
        )
        appScope.cancel()
    }

    @Test
    fun givenDescargaYCargaSinPausa_whenSeObserva_thenEntregaElFinDeDescargaAntesDeCarga() = runTest {
        val appScope = appScope()
        val load = CompletableDeferred<Unit>()
        val shared = SharedModel(scope = appScope) { report ->
            report(ModelPreparation.Downloading(progress = 1f))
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
        load.complete(value = Unit)

        assertEquals(
            expected = MODEL,
            actual = waiting.await(),
        )
        assertEquals(
            expected = MODEL,
            actual = joinedWhileLoading.await(),
        )
        val completed = listOf(ModelPreparation.Downloading(progress = 1f), ModelPreparation.Loading(downloaded = true))
        assertEquals(
            expected = completed,
            actual = first.takeLast(n = 2),
        )
        assertEquals(
            expected = completed,
            actual = second,
        )
        appScope.cancel()
    }

    /** El scope de la app, en el reloj de la prueba. */
    private fun TestScope.appScope(): CoroutineScope =
        CoroutineScope(context = SupervisorJob() + StandardTestDispatcher(scheduler = testScheduler))

    private companion object {
        const val MODEL = "modelo"
    }
}
