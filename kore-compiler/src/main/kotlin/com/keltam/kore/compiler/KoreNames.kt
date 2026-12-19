package com.keltam.kore.compiler

import com.squareup.kotlinpoet.ClassName
import com.squareup.kotlinpoet.MemberName

/**
 * Los nombres que el procesador lee y escribe. No depende de `kore` en Gradle (es un módulo KMP y el procesador corre
 * en la JVM del compilador): lo nombra aquí por su nombre calificado. Si algo de esta lista se mueve o se renombra en
 * `kore`, se cambia aquí; el test de compilación (`KoreProcessorTest`) compila contra el `kore` real y lo detecta.
 */
internal object KoreNames {
    private const val KORE_PACKAGE = "com.keltam.kore"

    private const val DRIVER_PACKAGE = "$KORE_PACKAGE.driver"
    const val SERIALIZABLE = "kotlinx.serialization.Serializable"
    val KORE_NAVIGATION = ClassName(
        packageName = "$KORE_PACKAGE.navigation",
        "KoreNavigation",
    )
    val KORE_DRIVER = ClassName(
        packageName = DRIVER_PACKAGE,
        "KoreDriver",
    )
    val KORE_DRIVER_POLICY = ClassName(
        packageName = DRIVER_PACKAGE,
        "KoreDriverPolicy",
    )

    const val KORE_THEME = "$KORE_PACKAGE.KoreTheme"
    const val OUTSIDE_THEME = "$KORE_PACKAGE.OutsideTheme"
    const val KORE = "$KORE_PACKAGE.Kore"
    const val GENERATED_PACKAGE = "$KORE_PACKAGE.generated"
    val MODULE_HINT = ClassName(
        packageName = KORE_PACKAGE,
        "KoreModuleHint",
    )

    const val KORE_MODULE = "$KORE_PACKAGE.KoreModule"
    const val KORE_MODEL = "$KORE_PACKAGE.KoreModel"
    const val ACTION = "$KORE_PACKAGE.Action"
    const val KORE_MANIFEST = "$KORE_PACKAGE.KoreManifest"
    const val KORE_VIEW_MODEL = "$KORE_PACKAGE.KoreViewModel"
    const val USE_CASE = "$KORE_PACKAGE.UseCase"
    const val REPOSITORY = "$KORE_PACKAGE.Repository"
    private const val SYNC_PACKAGE = "$KORE_PACKAGE.sync"
    const val CONCURRENT = "$SYNC_PACKAGE.Concurrent"
    const val QUEUE_KEY = "$SYNC_PACKAGE.QueueKey"
    const val SHARED_QUEUE = "$SYNC_PACKAGE.SharedQueue"
    val CALL_QUEUES = ClassName(
        packageName = SYNC_PACKAGE,
        "CallQueues",
    )
    val SYNC_MODULE = MemberName(
        packageName = SYNC_PACKAGE,
        simpleName = "koreSyncModule",
    )
    const val DATA_SOURCE = "$KORE_PACKAGE.DataSource"
    const val REMOTE_DS = "$KORE_PACKAGE.RemoteDS"
    const val SINGLE = "$KORE_PACKAGE.Single"
    const val FACTORY = "$KORE_PACKAGE.Factory"

    const val KOIN_SINGLE = "org.koin.core.annotation.Single"
    const val KOIN_FACTORY = "org.koin.core.annotation.Factory"
    const val KOIN_VIEW_MODEL = "org.koin.android.annotation.KoinViewModel"

    const val KOIN_CORE_VIEW_MODEL = "org.koin.core.annotation.KoinViewModel"

    /** El método de `KoreViewModel` que conecta el `when` generado. */
    const val BIND_KORE_INTENTS = "bindKoreIntents"

    val KORE_MANIFEST_CLASS = ClassName(
        packageName = KORE_PACKAGE,
        "KoreManifest",
    )

    /** Opt-in de nivel `ERROR` para los contratos que consume el código generado. */
    val KORE_INTERNAL_API = ClassName(
        packageName = KORE_PACKAGE,
        "KoreInternalApi",
    )

    /** Admite `@Named` de Kore, de Koin Annotations y otras anotaciones con el mismo nombre corto. */
    const val NAMED_SHORT_NAME = "Named"

    val OPT_IN = ClassName(
        packageName = "kotlin",
        "OptIn",
    )
    val KOIN_APPLICATION = ClassName(
        packageName = "org.koin.core",
        "KoinApplication",
    )
    val KOIN_APP_DECLARATION = ClassName(
        packageName = "org.koin.dsl",
        "KoinAppDeclaration",
    )
    val KOIN_START = MemberName(
        packageName = "org.koin.core.context",
        simpleName = "startKoin",
    )
    val KOIN_MODULE = ClassName(
        packageName = "org.koin.core.module",
        "Module",
    )
    val KOIN_MODULE_DSL = MemberName(
        packageName = "org.koin.dsl",
        simpleName = "module",
    )
    val KOIN_VIEW_MODEL_DSL = MemberName(
        packageName = "org.koin.core.module.dsl",
        simpleName = "viewModel",
    )
    val KOIN_ON_CLOSE = MemberName(
        packageName = "org.koin.dsl",
        simpleName = "onClose",
    )
    val KOIN_BIND = MemberName(
        packageName = "org.koin.dsl",
        simpleName = "bind",
    )
    val KOIN_NAMED = MemberName(
        packageName = "org.koin.core.qualifier",
        simpleName = "named",
    )
    private const val NETWORKING_PACKAGE = "$KORE_PACKAGE.networking"
    const val DTO_MAPPER = "$NETWORKING_PACKAGE.DtoMapper"
    const val HTTP_HEADERS = "$NETWORKING_PACKAGE.Headers"
    val HTTP_METHOD_ANNOTATIONS = listOf("Get", "Post", "Put", "Patch", "Delete")
        .associateWith { "$NETWORKING_PACKAGE.$it" }
    const val HTTP_PATH = "$NETWORKING_PACKAGE.Path"
    const val HTTP_QUERY = "$NETWORKING_PACKAGE.Query"
    const val HTTP_HEADER = "$NETWORKING_PACKAGE.Header"
    const val HTTP_BODY = "$NETWORKING_PACKAGE.Body"
    const val HTTP_URL = "$NETWORKING_PACKAGE.Url"
    val NETWORK_OUTPUT = ClassName(
        packageName = NETWORKING_PACKAGE,
        "NetworkOutput",
    )

    // NetworkOutput se expande a Output<T, NetworkError> en KSP.
    val OUTPUT = ClassName(
        packageName = "$KORE_PACKAGE.output",
        "Output",
    )
    val NETWORK_ERROR = ClassName(
        packageName = NETWORKING_PACKAGE,
        "NetworkError",
    )
    val NETWORK_ERROR_MAPPER = ClassName(
        packageName = NETWORKING_PACKAGE,
        "NetworkErrorMapper",
    )
    val SAFE_API_CALL = MemberName(
        packageName = NETWORKING_PACKAGE,
        simpleName = "safeApiCall",
    )
    val REQUIRE_SUCCESS = MemberName(
        packageName = NETWORKING_PACKAGE,
        simpleName = "requireSuccess",
    )
    val MAP_NETWORK_DTO = MemberName(
        packageName = NETWORKING_PACKAGE,
        simpleName = "mapNetworkDto",
    )
    val ENCODE_NETWORK_SCALAR = MemberName(
        packageName = NETWORKING_PACKAGE,
        simpleName = "encodeNetworkScalar",
    )
    val DECODE_NETWORK_SCALAR = MemberName(
        packageName = NETWORKING_PACKAGE,
        simpleName = "decodeNetworkScalar",
    )
    val JSON_ELEMENT = ClassName(
        packageName = "kotlinx.serialization.json",
        "JsonElement",
    )
    val JSON_NULL = ClassName(
        packageName = "kotlinx.serialization.json",
        "JsonNull",
    )
    val HTTP_CLIENT_MANIFEST = ClassName(
        packageName = NETWORKING_PACKAGE,
        "HttpClientManifest",
    )
    const val HTTP_CLIENT_INSTANCE = "$NETWORKING_PACKAGE.HttpClientInstance"
    val HTTP_CLIENT = ClassName(
        packageName = "io.ktor.client",
        "HttpClient",
    )
}
