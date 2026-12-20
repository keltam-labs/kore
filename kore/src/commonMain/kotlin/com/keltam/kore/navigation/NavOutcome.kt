package com.keltam.kore.navigation

import com.keltam.kore.KoreInternalApi

/** Acknowledgment from the router to the command sender. */
@KoreInternalApi
public data class NavOutcome(
    public val status: Status,
    public val error: Throwable? = null,
    public val routeType: String? = null,
) {
    /** Result of applying the command after checking navigation guards. */
    public enum class Status {
        Applied,
        Redirected,
        Cancelled,
        Rejected,
    }
}
