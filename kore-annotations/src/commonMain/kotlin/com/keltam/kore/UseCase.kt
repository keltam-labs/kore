package com.keltam.kore

/**
 * Domain use case registered in Koin as `factory { }`. Use a concrete, non-generic, non-inner class named
 * `<Base>UC`. Both the class and its primary constructor must be public or `internal`. Its sole public function,
 * `operator fun invoke`, may be `suspend` and return any type. Other declared functions and properties must be
 * private unless they override members. Nested types are allowed.
 *
 * Parameters may have different types. At most one `invoke` parameter may use a class from the same package, named
 * `<Base>Params`. A result class from that package must be named `<Base>Result`, even inside a wrapper such as
 * `Result` or `Flow`. These naming rules exclude types nested in the use case.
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
