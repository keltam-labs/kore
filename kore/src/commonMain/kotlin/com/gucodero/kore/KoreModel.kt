package com.gucodero.kore

/**
 * Un ViewModel que Kore registra en Koin (`viewModel { }`) y cuyos intents despacha solo.
 *
 * Debe ser una clase concreta, pública o `internal`, que extienda [KoreViewModel] con un intent `sealed`, y tener una
 * función [Action] por cada intent. Kore genera en su paquete `dispatch<ViewModel>Intent`, el `when (intent)` que
 * llama a cada [Action], y lo conecta al crear el ViewModel ([KoreViewModel.bindKoreIntents]): no se escribe un
 * `handleIntent`. La función es `internal`: un test del mismo módulo Gradle conecta el despacho con ella.
 *
 * Koin lo crea con su constructor primario y pide cada parámetro con `get()`. Con una anotación `@Named("…")` (la de
 * Koin Annotations, o cualquier `Named` con un `value`) lo pide con ese qualifier; si el tipo admite null, con
 * `getOrNull()`; y los parámetros con valor por defecto no se piden, así que quedan con ese valor.
 *
 * Si algo no cumple estas reglas, la compilación falla con un error `[Kore]` sobre el símbolo que lo causa.
 */
@Target(AnnotationTarget.CLASS)
@Retention(AnnotationRetention.SOURCE)
public annotation class KoreModel
