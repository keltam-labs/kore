package com.keltam.kore.navigation

import com.keltam.kore.KoreInternalApi
import com.keltam.kore.KoreViewModel
import kotlinx.serialization.json.JsonObject
import kotlin.time.Instant

/**
 * A route observed on a host's back stack.
 *
 * @property type Route serial name.
 * @property arguments Entry arguments as a JSON object.
 */
public data class KoreObservedRoute(
    public val type: String,
    public val arguments: JsonObject,
)

/** What caused the active entry to change. */
public enum class KoreNavigationCause {
    /** Navigation command issued by a ViewModel action. */
    Action,

    /** A guard redirected navigation to another route. */
    GuardRedirect,

    /** Back command issued by a ViewModel action. */
    Back,

    /** Return to a previous back stack entry without a router command, such as system or browser Back. */
    SystemBack,

    /** External change to an entry absent from the previous stack, such as Forward or a direct controller call. */
    External,

    /** Navigation requested through [KoreNavigation.navigate]. */
    Text,

    /** Navigation requested through a link. */
    DeepLink,
}

/**
 * Change of active entry, including the original and final routes.
 *
 * @property host Host where the final route became active.
 * @property from Route of the entry that triggered the change, even if it was on another host.
 * @property to Final route.
 * @property cause Source of the change.
 * @property moment Time of the change.
 * @property viewModel ViewModel that issued the command, if applicable.
 * @property action Action that issued the command, if applicable.
 */
public data class KoreNavigationEvent(
    public val host: KoreHostKey,
    public val from: KoreObservedRoute?,
    public val to: KoreObservedRoute,
    public val cause: KoreNavigationCause,
    public val moment: Instant,
    public val viewModel: String? = null,
    public val action: String? = null,
)

/** Active entry and its ViewModel if already present in the entry's store. */
@KoreInternalApi
public data class KoreActiveScreen(
    public val id: String,
    public val route: KoreObservedRoute,
    public val viewModel: KoreViewModel<*, *, *>?,
)
