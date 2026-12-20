package com.keltam.kore.driver

import com.keltam.kore.navigation.KoreHostKey
import com.keltam.kore.navigation.KoreObservedRoute
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/** A named host and the entry the policy allows the caller to inspect. */
public sealed interface KoreDriverScreen {
    public val host: KoreHostKey
    public val hostName: String

    public data class Visible(
        override val host: KoreHostKey,
        override val hostName: String,
        public val screen: String,
        public val route: KoreObservedRoute,
        public val description: String?,
        public val state: KoreDriverState,
        public val intents: List<KoreDriverIntent>,
    ) : KoreDriverScreen

    public data class Excluded(
        override val host: KoreHostKey,
        override val hostName: String,
    ) : KoreDriverScreen
}

/** An intent available on the active entry and its permitted destinations. */
public data class KoreDriverIntent(
    public val type: String,
    public val description: String?,
    public val inputSchema: JsonObject?,
    public val navigatesTo: List<KoreDriverTarget>,
)

/** A permitted destination declared by an intent. */
public class KoreDriverTarget internal constructor(
    public val type: String,
    // Tool output retains extension fields and the original key order.
    internal val fragment: JsonObject,
) {
    public val name: String? = fragment.string(key = "name")
    public val description: String? = fragment.string(key = "description")
}

/** State of a visible entry or the result of an action. */
public sealed interface KoreDriverState {
    public val shape: JsonObject?

    /** A successful encoding, including a JSON null. */
    public data class Encoded(
        public val value: JsonElement,
        override val shape: JsonObject?,
    ) : KoreDriverState

    /** No ViewModel or encoder, or a failure [error] reading or encoding the state. */
    public data class Unavailable(
        override val shape: JsonObject?,
        public val error: Throwable?,
    ) : KoreDriverState

    /** An action reached a destination whose state and shape are private. */
    public data object Excluded : KoreDriverState {
        override val shape: JsonObject? = null
    }
}
