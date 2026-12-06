package com.gucodero.kore.util

import kotlin.contracts.ExperimentalContracts
import kotlin.contracts.contract

/**
 * Una sección del estado que se carga de forma asíncrona: todavía nada ([None]), cargando ([Loading]), cargada
 * ([Success]), cargando la página siguiente con lo que ya había ([LoadMore]) o con error ([Error]).
 *
 * Las variantes se comparan por valor: dos estados con los mismos datos son iguales, así que un `UiState` que los
 * contenga no vuelve a emitir si se le asigna un estado igual al actual.
 *
 * Es para la app: lo guarda en su `UiState`, lo crea con las funciones de este archivo (`successResource()`,
 * `loadingResource()`…) y lo consulta con las demás. El runtime de Kore no lo lee.
 */
public sealed class ResourceState<out T> {

    /** Cargada con [data]. */
    public data class Success<T>(public val data: T) : ResourceState<T>()

    /**
     * La carga falló. [data] son los datos previos (solo cuando falló la página siguiente), [error] el mensaje y
     * [cause] la excepción, si la carga la pasó. [cause] se compara por identidad, porque `Throwable` no define
     * igualdad por valor.
     */
    public data class Error<T>(
        public val data: T?,
        public val error: String,
        public val cause: Throwable? = null,
    ) : ResourceState<T>()

    /**
     * Cargando, sin datos. No es un `data object` para conservar el tipo `Loading<T>` de [loadingResource]; como no
     * tiene datos, todas las instancias son iguales entre sí.
     */
    public class Loading<T> : ResourceState<T>() {
        override fun equals(other: Any?): Boolean = other is Loading<*>

        override fun hashCode(): Int = "Loading".hashCode()

        override fun toString(): String = "Loading"
    }

    /** Cargando la página siguiente; [data] es lo que ya había, para seguir mostrándolo. */
    public data class LoadMore<T>(public val data: T) : ResourceState<T>()

    /** Todavía no se pidió nada. */
    public data object None : ResourceState<Nothing>()
}

/** Crea un [ResourceState.Success] con [data]. */
public fun <T> successResource(data: T): ResourceState.Success<T> = ResourceState.Success(data)

/** Devuelve [ResourceState.None] con el tipo `ResourceState<T>`, para inicializar un campo del estado. */
public fun <T> noneResource(): ResourceState<T> = ResourceState.None

/** Crea un [ResourceState.Error]; [data] solo cuando falló la página siguiente y hay datos previos. */
public fun <T> errorResource(
    data: T? = null,
    error: String = "",
    cause: Throwable? = null,
): ResourceState.Error<T> = ResourceState.Error(data = data, error = error, cause = cause)

/** Crea un [ResourceState.Loading]. */
public fun <T> loadingResource(): ResourceState.Loading<T> = ResourceState.Loading()

/** Crea un [ResourceState.LoadMore] con los datos que ya había. */
public fun <T> loadMoreResource(data: T): ResourceState.LoadMore<T> = ResourceState.LoadMore(data)

/** Si es [ResourceState.Success]; si es `true`, el compilador lo trata como tal. */
@OptIn(ExperimentalContracts::class)
public fun <T> ResourceState<T>.isSuccess(): Boolean {
    contract { returns(true) implies (this@isSuccess is ResourceState.Success) }
    return this is ResourceState.Success
}

/** Si es [ResourceState.Error]; si es `true`, el compilador lo trata como tal. */
@OptIn(ExperimentalContracts::class)
public fun <T> ResourceState<T>.isError(): Boolean {
    contract { returns(true) implies (this@isError is ResourceState.Error) }
    return this is ResourceState.Error
}

/** Si es [ResourceState.Loading]; si es `true`, el compilador lo trata como tal. */
@OptIn(ExperimentalContracts::class)
public fun <T> ResourceState<T>.isLoading(): Boolean {
    contract { returns(true) implies (this@isLoading is ResourceState.Loading) }
    return this is ResourceState.Loading
}

/** Si es [ResourceState.LoadMore]; si es `true`, el compilador lo trata como tal. */
@OptIn(ExperimentalContracts::class)
public fun <T> ResourceState<T>.isLoadMore(): Boolean {
    contract { returns(true) implies (this@isLoadMore is ResourceState.LoadMore) }
    return this is ResourceState.LoadMore
}

/** Si es [ResourceState.None]; si es `true`, el compilador lo trata como tal. */
@OptIn(ExperimentalContracts::class)
public fun <T> ResourceState<T>.isNone(): Boolean {
    contract { returns(true) implies (this@isNone is ResourceState.None) }
    return this is ResourceState.None
}

/** Si no es [ResourceState.Success]. */
public fun <T> ResourceState<T>.isNotSuccess(): Boolean = !isSuccess()

/** Pasa a [ResourceState.Success] con [data]; con [combine], suma [data] a los datos que ya había (paginación). */
public fun <T> ResourceState<T>.toSuccess(
    data: T,
    combine: ((old: T, new: T) -> T)? = null,
): ResourceState<T> {
    if (combine == null) return ResourceState.Success(data)
    val oldData = unwrapOrNull()
    return ResourceState.Success(if (oldData != null) combine(oldData, data) else data)
}

/** Si está cargando: [ResourceState.Loading] o [ResourceState.LoadMore]. */
public fun <T> ResourceState<T>.isLoadingOrLoadMore(): Boolean = isLoading() || isLoadMore()

/** [ResourceState.LoadMore] si hay datos que conservar mientras carga; si no, [ResourceState.Loading]. */
public fun <T> ResourceState<T>.toLoadMoreOrLoading(): ResourceState<T> = when (this) {
    is ResourceState.Success -> ResourceState.LoadMore(data)
    is ResourceState.Error -> data?.let { ResourceState.LoadMore(it) } ?: ResourceState.Loading()
    is ResourceState.LoadMore -> ResourceState.LoadMore(data)
    else -> ResourceState.Loading()
}

/** Lo deja igual si es [ResourceState.Success]; si no, pasa a [ResourceState.Loading]. */
public fun <T> ResourceState<T>.toLoadingWhenNotSuccess(): ResourceState<T> =
    if (isSuccess()) this else ResourceState.Loading()

/** Aplica [block] salvo que sea [ResourceState.None], que se queda igual. */
public fun <T> ResourceState<T>.ifNotNone(block: ResourceState<T>.() -> ResourceState<T>): ResourceState<T> =
    if (isNone()) this else block()

/** Los datos ([unwrapOrNull]); si no hay, lanza [IllegalStateException]. */
public fun <T> ResourceState<T>.unwrap(): T = unwrapOrNull() ?: throw IllegalStateException("Data is null")

/** Los datos de [ResourceState.Success], [ResourceState.LoadMore] o [ResourceState.Error]; si no hay, `null`. */
public fun <T> ResourceState<T>.unwrapOrNull(): T? = when (this) {
    is ResourceState.Success -> data
    is ResourceState.Error -> data
    is ResourceState.LoadMore -> data
    else -> null
}

/** Si trae datos: [ResourceState.Success], [ResourceState.LoadMore] o un [ResourceState.Error] con datos previos. */
public fun <T> ResourceState<T>.containsData(): Boolean = when (this) {
    is ResourceState.Success -> true
    is ResourceState.Error -> data != null
    is ResourceState.LoadMore -> true
    else -> false
}

/** Transforma los datos con [transformer], conservando el estado de la carga. */
public fun <T, O> ResourceState<T>.transform(transformer: (T) -> O): ResourceState<O> = when (this) {
    is ResourceState.Success -> ResourceState.Success(transformer(data))
    is ResourceState.Error -> ResourceState.Error(data?.let(transformer), error, cause)
    is ResourceState.LoadMore -> ResourceState.LoadMore(transformer(data))
    is ResourceState.Loading -> ResourceState.Loading()
    is ResourceState.None -> ResourceState.None
}
