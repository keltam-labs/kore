package com.keltam.kore

/**
 * Un caso de uso del dominio que Kore registra en Koin como `factory { }`.
 *
 * Se llama `<Base>UC` y es una clase concreta, pública o `internal`, no genérica ni `inner`,
 * con un constructor primario público o `internal`.
 * Expone una sola función pública, `operator fun invoke`, que puede ser `suspend` y devolver cualquier tipo.
 * Las demás funciones y propiedades declaradas son privadas, salvo las que sobrescriben miembros.
 * Se permiten tipos anidados.
 *
 * Puede combinar parámetros de distintos tipos. Si un parámetro de `invoke` usa una clase del mismo paquete,
 * debe llamarse `<Base>Params` y hay a lo sumo un parámetro de esa clase. Si devuelve una clase del mismo
 * paquete, directamente o dentro de un tipo como `Result` o `Flow`, debe llamarse `<Base>Result`. Los tipos anidados en
 * el caso de uso quedan fuera de estas reglas de nombres.
 *
 * ```kotlin
 * @UseCase
 * class SaveAddressUC(private val addresses: AddressRepository) {
 *     suspend operator fun invoke(contactId: String, params: SaveAddressParams): Result<SaveAddressResult> =
 *         addresses.save(contactId, params)
 * }
 *
 * data class SaveAddressParams(val street: String, val city: String)
 * data class SaveAddressResult(val addressId: String, val created: Boolean)
 * ```
 */
@Target(AnnotationTarget.CLASS)
@Retention(value = AnnotationRetention.BINARY)
public annotation class UseCase
