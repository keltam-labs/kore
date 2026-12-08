package com.gucodero.kore.navigation

import com.gucodero.kore.KoreInternalApi

/** Confirmación enviada por el router a quien emitió la orden. */
@KoreInternalApi
public data class NavOutcome(
    public val status: Status,
    public val error: Throwable? = null,
    public val routeType: String? = null,
) {
    /** Resultado de aplicar la orden tras comprobar los guards. */
    public enum class Status {
        Applied,
        Redirected,
        Cancelled,
        Rejected,
    }
}
