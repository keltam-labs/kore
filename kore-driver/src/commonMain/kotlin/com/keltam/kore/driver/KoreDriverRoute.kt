package com.keltam.kore.driver

import com.keltam.kore.navigation.KoreHostKey
import kotlinx.serialization.json.JsonObject

/** Available ways to reach [to]. Only direct destinations expose their argument schema. */
public data class KoreDriverRoute(
    public val to: String,
    public val direct: Boolean,
    public val inputSchema: JsonObject?,
    public val path: List<KoreDriverStep>?,
)

/** Dispatch [intent] on [host] using the active instance ID of the route named by [screen]. */
public data class KoreDriverStep(
    public val host: KoreHostKey,
    public val screen: String,
    public val intent: String,
    public val to: String,
)
