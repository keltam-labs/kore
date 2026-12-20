package com.keltam.kore.output

import kotlin.contracts.ExperimentalContracts
import kotlin.contracts.contract

/** Checks for [Output.Success] and exposes its data inside the conditional. */
@OptIn(ExperimentalContracts::class)
public fun <T, E> Output<T, E>.isSuccess(): Boolean {
    contract { returns(value = true) implies (this@isSuccess is Output.Success<T>) }
    return this is Output.Success
}

/** Checks for [Output.Failure] and exposes its error inside the conditional. */
@OptIn(ExperimentalContracts::class)
public fun <T, E> Output<T, E>.isFailure(): Boolean {
    contract { returns(value = true) implies (this@isFailure is Output.Failure<E>) }
    return this is Output.Failure
}

/** Returns the data on success or `null` on failure. */
public fun <T, E> Output<T, E>.getOrNull(): T? = when (this) {
    is Output.Success -> data
    is Output.Failure -> null
}

/** Returns the error on failure or `null` on success. */
public fun <T, E> Output<T, E>.errorOrNull(): E? = when (this) {
    is Output.Success -> null
    is Output.Failure -> error
}
