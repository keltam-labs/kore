package com.gucodero.kore

/**
 * Un ViewModel que Kore registra en Koin (`viewModel { }`) y cuyos intents despacha solo.
 *
 * Debe extender [KoreViewModel] con un intent `sealed`, y tener una función [Action] por cada intent. Kore genera
 * el `when (intent)` que llama a cada [Action] y lo conecta al crear el ViewModel ([KoreViewModel.bindKoreIntents]):
 * no se escribe un `handleIntent`. Las dependencias del constructor se piden a Koin con `get()`.
 */
@Target(AnnotationTarget.CLASS)
@Retention(AnnotationRetention.SOURCE)
public annotation class KoreModel
