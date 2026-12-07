package com.gucodero.kore

/**
 * Un ViewModel que Kore registra en Koin (`viewModel { }`) y cuyos intents despacha solo.
 *
 * Debe ser una clase concreta, pública o `internal`, que extienda [KoreViewModel] con un intent `sealed`, y tener una
 * función [Action] por cada intent. Kore genera en su paquete `dispatch<ViewModel>Intent`, el `when (intent)` que
 * llama a cada [Action], y lo conecta al crear el ViewModel ([KoreViewModel.bindKoreIntents]): no se escribe un
 * `handleIntent`. La función es `internal`: un test del mismo módulo Gradle conecta el despacho con ella.
 *
 * Koin lo crea con su constructor primario y pide los parámetros con `get()` o `getOrNull()` si admiten null.
 * Con [Named] pasa el qualifier al mismo getter. Los parámetros con valor por defecto conservan ese valor.
 *
 * Si algo no cumple estas reglas, la compilación falla con un error `[Kore]` sobre el símbolo que lo causa.
 */
@Target(AnnotationTarget.CLASS)
@Retention(AnnotationRetention.SOURCE)
public annotation class KoreModel(
    /** Qué hace la pantalla asociada, para el Kore spec. */
    @Deprecated("Usa @KoreScreen(description = …) para describir la pantalla.")
    val description: String = "",
)
