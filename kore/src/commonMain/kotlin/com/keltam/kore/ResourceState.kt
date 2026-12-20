package com.keltam.kore

import kotlin.contracts.ExperimentalContracts
import kotlin.contracts.contract

/**
 * Resource state for asynchronously loaded UI data. Starts at [None], then [Loading], [Success], [LoadMore] with
 * previous data or [Error]. Variants compare by value, so assigning equal data to an enclosing `UiState` causes no
 * new emission.
 *
 * Apps store this in `UiState`, construct it with helpers such as `successResource()` and `loadingResource()` and
 * query it with the other functions here. The Kore runtime never reads it.
 */
public sealed class ResourceState<out T> {
    /** Loaded [data] successfully. */
    public data class Success<T>(
        public val data: T,
    ) : ResourceState<T>()

    /**
     * Loading failed. [data] holds previous data only for a failed next page. [error] is the message and [cause] the
     * optional exception. `Throwable` uses identity equality for [cause].
     */
    public data class Error<T>(
        public val data: T?,
        public val error: String,
        public val cause: Throwable? = null,
    ) : ResourceState<T>()

    /**
     * Loading without data. A class preserves the `Loading<T>` type of [loadingResource]. All instances compare
     * equal because they hold no data.
     */
    public class Loading<T> : ResourceState<T>() {
        override fun equals(other: Any?): Boolean = other is Loading<*>

        override fun hashCode(): Int = "Loading".hashCode()

        override fun toString(): String = "Loading"
    }

    /** Loading the next page while keeping existing [data] visible. */
    public data class LoadMore<T>(
        public val data: T,
    ) : ResourceState<T>()

    /** No request yet. */
    public data object None : ResourceState<Nothing>()
}

/** Creates a [ResourceState.Success] with [data]. */
public fun <T> successResource(data: T): ResourceState.Success<T> = ResourceState.Success(data = data)

/** Returns [ResourceState.None] typed as `ResourceState<T>` for state initialization. */
public fun <T> noneResource(): ResourceState<T> = ResourceState.None

/**
 * Creates a [ResourceState.Error]. Supply [data] only when loading the next page failed and previous data exists.
 */
public fun <T> errorResource(
    data: T? = null,
    error: String = "",
    cause: Throwable? = null,
): ResourceState.Error<T> = ResourceState.Error(
    data = data,
    error = error,
    cause = cause,
)

/** Creates a [ResourceState.Loading]. */
public fun <T> loadingResource(): ResourceState.Loading<T> = ResourceState.Loading()

/** Creates a [ResourceState.LoadMore] with existing data. */
public fun <T> loadMoreResource(data: T): ResourceState.LoadMore<T> = ResourceState.LoadMore(data = data)

/** Checks for [ResourceState.Success] and enables a smart cast when true. */
@OptIn(ExperimentalContracts::class)
public fun <T> ResourceState<T>.isSuccess(): Boolean {
    contract { returns(value = true) implies (this@isSuccess is ResourceState.Success) }
    return this is ResourceState.Success
}

/** Checks for [ResourceState.Error] and enables a smart cast when true. */
@OptIn(ExperimentalContracts::class)
public fun <T> ResourceState<T>.isError(): Boolean {
    contract { returns(value = true) implies (this@isError is ResourceState.Error) }
    return this is ResourceState.Error
}

/** Checks for [ResourceState.Loading] and enables a smart cast when true. */
@OptIn(ExperimentalContracts::class)
public fun <T> ResourceState<T>.isLoading(): Boolean {
    contract { returns(value = true) implies (this@isLoading is ResourceState.Loading) }
    return this is ResourceState.Loading
}

/** Checks for [ResourceState.LoadMore] and enables a smart cast when true. */
@OptIn(ExperimentalContracts::class)
public fun <T> ResourceState<T>.isLoadMore(): Boolean {
    contract { returns(value = true) implies (this@isLoadMore is ResourceState.LoadMore) }
    return this is ResourceState.LoadMore
}

/** Checks for [ResourceState.None] and enables a smart cast when true. */
@OptIn(ExperimentalContracts::class)
public fun <T> ResourceState<T>.isNone(): Boolean {
    contract { returns(value = true) implies (this@isNone is ResourceState.None) }
    return this is ResourceState.None
}

/** Whether this is anything other than [ResourceState.Success]. */
public fun <T> ResourceState<T>.isNotSuccess(): Boolean = !isSuccess()

/**
 * Transitions to [ResourceState.Success] with [data]. For pagination, [combine] merges existing data with [data]
 * whenever [containsData] holds, even for `null` with nullable `T`. Otherwise uses [data] alone.
 */
public fun <T> ResourceState<T>.toSuccess(
    data: T,
    combine: ((old: T, new: T) -> T)? = null,
): ResourceState<T> {
    if (combine == null) {
        return ResourceState.Success(data = data)
    }
    val newData = when (this) {
        is ResourceState.Success -> combine(this.data, data)
        is ResourceState.LoadMore -> combine(this.data, data)
        is ResourceState.Error -> this.data?.let { combine(it, data) } ?: data
        is ResourceState.Loading, is ResourceState.None -> data
    }
    return ResourceState.Success(data = newData)
}

/** Whether loading is in progress ([ResourceState.Loading] or [ResourceState.LoadMore]). */
public fun <T> ResourceState<T>.isLoadingOrLoadMore(): Boolean = isLoading() || isLoadMore()

/** Returns [ResourceState.LoadMore] when preserving data during loading, otherwise [ResourceState.Loading]. */
public fun <T> ResourceState<T>.toLoadMoreOrLoading(): ResourceState<T> = when (this) {
    is ResourceState.Success -> ResourceState.LoadMore(data = data)
    is ResourceState.Error -> data?.let { ResourceState.LoadMore(data = it) } ?: ResourceState.Loading()
    is ResourceState.LoadMore -> ResourceState.LoadMore(data = data)
    is ResourceState.Loading, is ResourceState.None -> ResourceState.Loading()
}

/**
 * Data from [ResourceState.Success] or [ResourceState.LoadMore], including `null` for nullable `T`, or previous data
 * from [ResourceState.Error]. Throws [IllegalStateException] for [ResourceState.Loading], [ResourceState.None] or an
 * error without previous data.
 */
public fun <T> ResourceState<T>.unwrap(): T = when (this) {
    is ResourceState.Success -> data
    is ResourceState.LoadMore -> data
    is ResourceState.Error -> data ?: throw IllegalStateException("$this has no data")
    is ResourceState.Loading, is ResourceState.None -> throw IllegalStateException("$this has no data")
}

/**
 * Returns data from [ResourceState.Success], [ResourceState.LoadMore] or [ResourceState.Error], or `null` if absent.
 */
public fun <T> ResourceState<T>.unwrapOrNull(): T? = when (this) {
    is ResourceState.Success -> data
    is ResourceState.Error -> data
    is ResourceState.LoadMore -> data
    is ResourceState.Loading, is ResourceState.None -> null
}

/**
 * Whether this holds data ([ResourceState.Success], [ResourceState.LoadMore] or [ResourceState.Error] with previous
 * data).
 */
public fun <T> ResourceState<T>.containsData(): Boolean = when (this) {
    is ResourceState.Success -> true
    is ResourceState.Error -> data != null
    is ResourceState.LoadMore -> true
    is ResourceState.Loading, is ResourceState.None -> false
}

/** Maps data with [transformer] while preserving loading status. */
public fun <T, O> ResourceState<T>.transform(transformer: (T) -> O): ResourceState<O> = when (this) {
    is ResourceState.Success -> ResourceState.Success(data = transformer(data))
    is ResourceState.Error -> ResourceState.Error(
        data = data?.let(block = transformer),
        error = error,
        cause = cause,
    )
    is ResourceState.LoadMore -> ResourceState.LoadMore(data = transformer(data))
    is ResourceState.Loading -> ResourceState.Loading()
    is ResourceState.None -> ResourceState.None
}
