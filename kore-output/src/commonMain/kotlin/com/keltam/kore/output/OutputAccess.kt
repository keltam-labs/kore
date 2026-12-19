package com.keltam.kore.output

import kotlin.contracts.ExperimentalContracts
import kotlin.contracts.contract

/** Indica si el resultado es un [Output.Success] y permite acceder a su dato dentro del condicional. */
@OptIn(ExperimentalContracts::class)
public fun <T, E> Output<T, E>.isSuccess(): Boolean {
    contract { returns(value = true) implies (this@isSuccess is Output.Success<T>) }
    return this is Output.Success
}

/** Indica si el resultado es un [Output.Failure] y permite acceder a su error dentro del condicional. */
@OptIn(ExperimentalContracts::class)
public fun <T, E> Output<T, E>.isFailure(): Boolean {
    contract { returns(value = true) implies (this@isFailure is Output.Failure<E>) }
    return this is Output.Failure
}

/** Devuelve el dato del éxito o `null` si el resultado es un fallo. */
public fun <T, E> Output<T, E>.getOrNull(): T? = when (this) {
    is Output.Success -> data
    is Output.Failure -> null
}

/** Devuelve el error del fallo o `null` si el resultado es un éxito. */
public fun <T, E> Output<T, E>.errorOrNull(): E? = when (this) {
    is Output.Success -> null
    is Output.Failure -> error
}
