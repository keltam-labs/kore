package com.keltam.kore.compiler.resolver

import com.google.devtools.ksp.processing.Resolver
import com.google.devtools.ksp.symbol.ClassKind
import com.google.devtools.ksp.symbol.KSClassDeclaration
import com.google.devtools.ksp.symbol.KSFile
import com.google.devtools.ksp.symbol.KSFunctionDeclaration
import com.google.devtools.ksp.symbol.Modifier
import com.keltam.kore.compiler.KoreNames
import com.keltam.kore.compiler.model.LayerNames
import com.keltam.kore.compiler.model.RemoteDataSourceSpec
import com.keltam.kore.compiler.model.RemoteFunctionSpec
import com.keltam.kore.compiler.model.RemoteParameterSpec
import com.keltam.kore.compiler.model.RemoteParameterSpec.Kind
import com.keltam.kore.compiler.model.RemoteResponseSpec
import com.keltam.kore.compiler.model.remotePlaceholder
import com.squareup.kotlinpoet.ClassName
import com.squareup.kotlinpoet.LIST
import com.squareup.kotlinpoet.ParameterSpec
import com.squareup.kotlinpoet.ParameterizedTypeName
import com.squareup.kotlinpoet.ParameterizedTypeName.Companion.parameterizedBy
import com.squareup.kotlinpoet.TypeName
import com.squareup.kotlinpoet.UNIT
import com.squareup.kotlinpoet.ksp.toClassName

internal data class ResolvedRemoteDataSource(
    val spec: RemoteDataSourceSpec,
    val declaration: KSClassDeclaration,
    val files: List<KSFile>,
    val functionDeclarations: List<KSFunctionDeclaration>,
)

internal class RemoteDataSourceResolver(
    private val resolver: Resolver,
    private val logger: TrackingLogger,
    private val mappers: List<ResolvedDtoMapper>,
) {
    private val parameterAnnotations = mapOf(
        KoreNames.HTTP_PATH to Kind.PATH,
        KoreNames.HTTP_QUERY to Kind.QUERY,
        KoreNames.HTTP_HEADER to Kind.HEADER,
        KoreNames.HTTP_BODY to Kind.BODY,
        KoreNames.HTTP_URL to Kind.URL,
    )
    private val headerName = Regex(pattern = "[!#\$%&'*+.^_`|~0-9A-Za-z-]+")
    private val scheme = Regex(pattern = "^[A-Za-z][A-Za-z0-9+.-]*:")
    private val scalarTypes = setOf(
        "Boolean",
        "Byte",
        "Short",
        "Int",
        "Long",
        "Float",
        "Double",
        "Char",
        "String",
        "UByte",
        "UShort",
        "UInt",
        "ULong",
        "BooleanArray",
        "ByteArray",
        "ShortArray",
        "IntArray",
        "LongArray",
        "FloatArray",
        "DoubleArray",
        "CharArray",
        "UByteArray",
        "UShortArray",
        "UIntArray",
        "ULongArray",
    ).map { "kotlin.$it" }.toSet()

    private val collectionTypes = setOf("List", "MutableList", "Set", "MutableSet", "Map", "MutableMap")
        .map { "kotlin.collections.$it" }
        .toSet()

    fun resolve(
        declaration: KSClassDeclaration,
        client: String,
    ): ResolvedRemoteDataSource? {
        val label = "@RemoteDS ${declaration.displayName()}"
        if (classNamed(name = KoreNames.NETWORK_ERROR.canonicalName) == null) {
            logger.error(
                message = "$label necesita kore-networking. Activa networking() en el plugin de Kore",
                symbol = declaration,
            )
            return null
        }
        if (!LayerNames.matchesDataSource(
                name = declaration.simpleName.asString(),
                annotation = "RemoteDS",
            )
        ) {
            logger.error(
                message = "$label debe llamarse <Base>RemoteDS",
                symbol = declaration,
            )
            return null
        }
        val accessible = declaration.isAccessibleInModule()
        if (!accessible || declaration.typeParameters.isNotEmpty()) {
            logger.error(
                message = "$label requiere una interfaz pública o internal accesible y sin genéricos",
                symbol = declaration,
            )
            return null
        }
        if (declaration.getAllProperties().any()) {
            logger.error(
                message = "$label no admite propiedades",
                symbol = declaration,
            )
            return null
        }

        val contract = declaration.toClassName()
        val implementation = ClassName(
            packageName = contract.packageName,
            contract.simpleNames.joinToString(separator = "_") + "Impl",
        )
        val members = declaration
            .getAllFunctions()
            .filter { it.isAbstract && it.parentDeclaration?.displayName() != "kotlin.Any" }
            .toList()
        val resolved = members.mapNotNull {
            member ->
            function(
                function = member,
                contract = declaration,
            )?.let {
                member to
                    it
            }
        }
        val functions = resolved.map { it.second }
        val usedMappers = functions.flatMap { listOfNotNull(it.bodyMapper, it.response?.mapper) }.toSet()
        val files =
            listOfNotNull(element = declaration.containingFile) + members.mapNotNull { it.containingFile } +
                mappers.filter { it.member in usedMappers }.mapNotNull { it.declaration.containingFile }
        return ResolvedRemoteDataSource(
            spec = RemoteDataSourceSpec(
                contract = contract,
                implementation = implementation,
                client = client.takeIf { it.isNotBlank() },
                functions = functions,
            ),
            declaration = declaration,
            files = files.distinct(),
            functionDeclarations = resolved.map { it.first },
        )
    }

    private fun function(
        function: KSFunctionDeclaration,
        contract: KSClassDeclaration,
    ): RemoteFunctionSpec? {
        val label = "@RemoteDS ${contract.displayName()}.${function.simpleName.asString()}"

        fun invalid(message: String): RemoteFunctionSpec? {
            logger.error(
                message = "$label $message",
                symbol = function,
            )
            return null
        }
        if (Modifier.SUSPEND !in function.modifiers) {
            return invalid(message = "debe ser suspend")
        }
        if (function.extensionReceiver != null || function.typeParameters.isNotEmpty() ||
            function.contextParameters.isNotEmpty() || !function.isVisibleInModule()
        ) {
            return invalid(
                message = "requiere una función accesible, sin receptor, genéricos ni parámetros de contexto",
            )
        }

        val http = KoreNames.HTTP_METHOD_ANNOTATIONS.mapNotNull { (name, qualifiedName) ->
            function.findAnnotation(fqn = qualifiedName)?.let { name to it }
        }
        val (method, annotation) = http.singleOrNull()
            ?: return invalid(message = "requiere exactamente una anotación de método HTTP")
        val path = annotation.argument(name = "path") as? String ?: ""

        val signature = function.asMemberOf(containing = contract.asStarProjectedType())
        val result = signature.returnType?.expandedType() as? ParameterizedTypeName
        if (result == null || result.isNullable || result.rawType != KoreNames.OUTPUT ||
            result.typeArguments.size != 2 ||
            result.typeArguments[1] != KoreNames.NETWORK_ERROR
        ) {
            return invalid(message = "debe devolver ${KoreNames.NETWORK_OUTPUT.simpleName}<T>")
        }
        val payload = result.typeArguments.first()

        val args = function.parameters.mapIndexed { index, parameter ->
            val name = parameter.name?.asString() ?: return invalid(message = "requiere parámetros con nombre")
            val matching = parameterAnnotations.mapNotNull { (qualifiedName, kind) ->
                parameter.findAnnotation(fqn = qualifiedName)?.let { kind to it }
            }
            val (kind, binding) = matching.singleOrNull()
                ?: return invalid(message = "el parámetro $name requiere exactamente una anotación HTTP de parámetro")
            val type = signature.parameterTypes[index]?.expandedType()
                ?: return invalid(message = "no puede resolver el tipo de $name")
            if (parameter.isVararg) {
                return invalid(message = "el parámetro $name no admite vararg")
            }
            if (kind == Kind.PATH && type.isNullable) {
                return invalid(message = "@Path requiere un parámetro no nulo")
            }
            if (kind == Kind.URL &&
                (type.isNullable || type.rawClass()?.canonicalName !in setOf("kotlin.String", "io.ktor.http.Url"))
            ) {
                return invalid(message = "@Url requiere un String o Url no nulo")
            }
            val httpName = (binding.argument(name = "name") as? String).orEmpty().ifEmpty { name }
            if (kind == Kind.HEADER &&
                !headerName.matches(input = httpName)
            ) {
                return invalid(message = "@Header tiene un nombre inválido: $httpName")
            }
            val repeated = kind == Kind.QUERY &&
                type.rawClass()?.canonicalName?.let {
                    classNamed(
                        name = it,
                    )?.isOrExtends(qualifiedName = "kotlin.collections.Iterable")
                } ==
                true
            RemoteParameterSpec(
                parameter = ParameterSpec
                    .builder(
                        name = name,
                        type = type,
                    ).build(),
                kind = kind,
                name = httpName,
                repeated = repeated,
                nullable = type.isNullable,
            )
        }

        val urls = args.count { it.kind == Kind.URL }
        if (urls > 1) {
            return invalid(message = "admite un solo @Url")
        }
        if (urls == 1 && path.isNotEmpty()) {
            return invalid(message = "@Url requiere una ruta vacía")
        }
        if (urls == 0 && path.isEmpty()) {
            return invalid(message = "una ruta vacía requiere @Url")
        }
        if (path.startsWith(char = '/')) {
            return invalid(message = "requiere una ruta relativa a la URL base, sin / inicial")
        }
        if (scheme.containsMatchIn(input = path) || '?' in path || '#' in path ||
            remotePlaceholder
                .replace(
                    input = path,
                    replacement = "",
                ).any { it == '{' || it == '}' }
        ) {
            return invalid(message = "requiere una ruta HTTP relativa con marcadores {nombre}")
        }

        val placeholders = remotePlaceholder.findAll(input = path).map { it.groupValues[1] }.toSet()
        val paths = args.filter { it.kind == Kind.PATH }
        if (paths.distinctBy { it.name }.size != paths.size) {
            return invalid(message = "repite un nombre de @Path")
        }
        val missing = placeholders - paths.map { it.name }.toSet()
        if (missing.isNotEmpty()) {
            return invalid(message = "tiene marcadores sin @Path: ${missing.joinToString()}")
        }
        val extra = paths.map { it.name }.toSet() - placeholders
        if (extra.isNotEmpty()) {
            return invalid(message = "tiene @Path sin marcador: ${extra.joinToString()}")
        }

        val bodies = args.filter { it.kind == Kind.BODY }
        if (bodies.size > 1) {
            return invalid(message = "admite un solo @Body")
        }
        if (bodies.isNotEmpty() && (method == "Get" || method == "Delete")) {
            return invalid(message = "@$method no admite @Body")
        }

        val headers = function
            .findAnnotation(
                fqn = KoreNames.HTTP_HEADERS,
            )?.strings(name = "value")
            .orEmpty()
            .map { header ->
                val name = header.substringBefore(delimiter = ':')
                val value = header
                    .substringAfter(
                        delimiter = ':',
                        missingDelimiterValue = "",
                    ).trim(' ', '\t')
                if (':' !in header || !headerName.matches(input = name) ||
                    value.any { (it < ' ' && it != '\t') || it == '\u007f' }
                ) {
                    return invalid(message = "tiene un @Headers mal formado: $header. Usa \"Nombre: valor\"")
                }
                name to value
            }

        val body = bodies.singleOrNull()?.parameter?.type
        val matchingBody = if (body == null) {
            emptyList()
        } else {
            mappers.filter { it.receiver == body.copy(nullable = false) && isSerializable(type = it.result) }
        }
        if (matchingBody.size >
            1
        ) {
            return invalid(
                message = "tiene un @DtoMapper de cuerpo ambiguo: ${matchingBody.joinToString { it.signature }}",
            )
        }
        val bodyMapper = matchingBody.singleOrNull()
        if (body != null && bodyMapper == null && !isSerializable(type = body)) {
            val type = body.rawClass()?.simpleName ?: "Cuerpo"
            val dto = "${type}Dto"
            val receiver = body.copy(nullable = false)
            return invalid(
                message = "requiere un @Body serializable. " +
                    "Declara @DtoMapper fun $receiver.to$dto(): $dto con retorno serializable",
            )
        }

        val response = if (payload ==
            UNIT
        ) {
            null
        } else {
            response(
                payload = payload,
                label = label,
                function = function,
            ) ?: return null
        }
        val bodyWireType =
            bodyMapper?.result?.let { it.copy(nullable = it.isNullable || body?.isNullable == true) } ?: body
        return RemoteFunctionSpec(
            name = function.simpleName.asString(),
            returnType = result,
            method = method,
            path = path,
            headers = headers,
            parameters = args,
            bodyMapper = bodyMapper?.member,
            bodyWireType = bodyWireType,
            response = response,
        )
    }

    private fun response(
        payload: TypeName,
        label: String,
        function: KSFunctionDeclaration,
    ): RemoteResponseSpec? {
        val element = (payload as? ParameterizedTypeName)?.takeIf { it.rawType == LIST }?.typeArguments?.singleOrNull()

        fun matching(target: TypeName) = mappers.filter {
            it.result == target.copy(nullable = false) && isSerializable(type = it.receiver)
        }
        val exact = matching(target = payload)
        val elementMatches = if (exact.isEmpty() && element != null) matching(target = element) else emptyList()
        val matches = exact.ifEmpty { elementMatches }
        val mapElements = elementMatches.isNotEmpty()
        if (matches.size > 1) {
            logger.error(
                message = "$label tiene un @DtoMapper de respuesta ambiguo: ${matches.joinToString { it.signature }}",
                symbol = function,
            )
            return null
        }
        val mapper = matches.singleOrNull()
        val wireType = when {
            mapper == null -> payload
            mapElements ->
                LIST
                    .parameterizedBy(
                        mapper.receiver.copy(
                            nullable =
                                requireNotNull(value = element).isNullable || mapper.receiver.isNullable,
                        ),
                    ).copy(nullable = payload.isNullable)
            else -> mapper.receiver.copy(nullable = payload.isNullable || mapper.receiver.isNullable)
        }
        if (!isSerializable(type = wireType)) {
            val target = element ?: payload
            val name = target.rawClass()?.simpleName ?: "Respuesta"
            val dto = ClassName(
                packageName = "",
                "${name}Dto",
            )
            val returnType = target.copy(nullable = false)
            logger.error(
                message = "$label requiere una respuesta serializable. " +
                    "Declara @DtoMapper fun $dto.to$name(): $returnType con receptor serializable",
                symbol = function,
            )
            return null
        }
        return RemoteResponseSpec(
            wireType = wireType,
            mapper = mapper?.member,
            mapElements = mapElements,
            nullableElements = element?.isNullable == true,
            nullablePayload = payload.isNullable,
        )
    }

    private fun isSerializable(type: TypeName): Boolean {
        val name = type.rawClass()?.canonicalName ?: return false
        if (name in scalarTypes) {
            return true
        }
        val arguments = (type as? ParameterizedTypeName)?.typeArguments.orEmpty()
        val declaration = classNamed(name = name)
        return (
            name in collectionTypes || declaration?.classKind == ClassKind.ENUM_CLASS ||
                declaration?.findAnnotation(fqn = KoreNames.SERIALIZABLE) != null
        ) && arguments.all(predicate = ::isSerializable)
    }

    private fun classNamed(name: String): KSClassDeclaration? =
        resolver.getClassDeclarationByName(name = resolver.getKSNameFromString(name = name))
}
