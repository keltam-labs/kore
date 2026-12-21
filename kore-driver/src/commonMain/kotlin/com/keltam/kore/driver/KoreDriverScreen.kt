package com.keltam.kore.driver

import com.keltam.kore.navigation.KoreHostKey
import com.keltam.kore.navigation.KoreObservedRoute
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/** An active host and the entry the policy allows the caller to inspect. */
public sealed interface KoreDriverScreen {
    public val host: KoreHostKey

    public data class Visible(
        override val host: KoreHostKey,
        public val screen: String,
        public val route: KoreObservedRoute,
        public val description: String?,
        public val state: KoreDriverState,
        public val intents: List<KoreDriverIntent>,
    ) : KoreDriverScreen

    public data class Excluded(
        override val host: KoreHostKey,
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

    /** A successful encoding. The driver always returns valid JSON in [value], including JSON null. */
    public data class Encoded(
        public val value: JsonElement,
        override val shape: JsonObject?,
    ) : KoreDriverState

    /** [error] is the getter or encoder failure, or null if there is no ViewModel or the encoder produced no state. */
    @ConsistentCopyVisibility
    public data class Unavailable internal constructor(
        override val shape: JsonObject?,
        public val error: Throwable?,
        internal val readFailure: Boolean = false,
    ) : KoreDriverState

    /** An action reached a destination whose state and shape are private. */
    public data object Excluded : KoreDriverState {
        override val shape: JsonObject? = null
    }
}
