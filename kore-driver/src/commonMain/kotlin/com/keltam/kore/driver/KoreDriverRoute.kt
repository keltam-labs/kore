package com.keltam.kore.driver

import kotlinx.serialization.json.JsonObject

/** Available ways to reach [to]. Only direct destinations expose their argument schema. */
public data class KoreDriverRoute(
    public val to: String,
    public val direct: Boolean,
    public val inputSchema: JsonObject?,
    public val path: List<KoreDriverStep>?,
)

/** [screen] is a route serial name. Dispatch requires the active instance ID instead. */
public data class KoreDriverStep(
    public val screen: String,
    public val intent: String,
    public val to: String,
)
