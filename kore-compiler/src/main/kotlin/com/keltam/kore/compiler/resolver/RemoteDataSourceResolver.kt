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
    private val headerName = Regex("[!#\$%&'*+.^_`|~0-9A-Za-z-]+")
    private val scheme = Regex("^[A-Za-z][A-Za-z0-9+.-]*:")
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
        if (classNamed(KoreNames.NETWORK_ERROR.canonicalName) == null) {
            logger.error("$label necesita kore-networking. Activa networking() en el plugin de Kore", declaration)
            return null
        }
        if (!LayerNames.matchesDataSource(declaration.simpleName.asString(), "RemoteDS")) {
            logger.error("$label debe llamarse <Base>RemoteDS", declaration)
            return null
        }
        val accessible = declaration.isAccessibleInModule()
        if (!accessible || declaration.typeParameters.isNotEmpty()) {
            logger.error("$label requiere una interfaz pública o internal accesible y sin genéricos", declaration)
            return null
        }
        if (declaration.getAllProperties().any()) {
            logger.error("$label no admite propiedades", declaration)
            return null
        }

        val contract = declaration.toClassName()
        val implementation = ClassName(contract.packageName, contract.simpleNames.joinToString("_") + "Impl")
        val members = declaration
            .getAllFunctions()
            .filter { it.isAbstract && it.parentDeclaration?.displayName() != "kotlin.Any" }
            .toList()
        val resolved = members.mapNotNull { member -> function(member, declaration)?.let { member to it } }
        val functions = resolved.map { it.second }
        val usedMappers = functions.flatMap { listOfNotNull(it.bodyMapper, it.response?.mapper) }.toSet()
        val files =
            listOfNotNull(declaration.containingFile) + members.mapNotNull { it.containingFile } +
                mappers.filter { it.member in usedMappers }.mapNotNull { it.declaration.containingFile }
        return ResolvedRemoteDataSource(
            RemoteDataSourceSpec(contract, implementation, client.takeIf { it.isNotBlank() }, functions),
            declaration,
            files.distinct(),
            resolved.map { it.first },
        )
    }

    private fun function(
        function: KSFunctionDeclaration,
        contract: KSClassDeclaration,
    ): RemoteFunctionSpec? {
        val label = "@RemoteDS ${contract.displayName()}.${function.simpleName.asString()}"

        fun invalid(message: String): RemoteFunctionSpec? {
            logger.error("$label $message", function)
            return null
        }
        if (Modifier.SUSPEND !in function.modifiers) {
            return invalid("debe ser suspend")
        }
        if (function.extensionReceiver != null || function.typeParameters.isNotEmpty() ||
            function.contextParameters.isNotEmpty() || !function.isVisibleInModule()
        ) {
            return invalid("requiere una función accesible, sin receptor, genéricos ni parámetros de contexto")
        }

        val http = KoreNames.HTTP_METHOD_ANNOTATIONS.mapNotNull { (name, qualifiedName) ->
            function.findAnnotation(qualifiedName)?.let { name to it }
        }
        val (method, annotation) = http.singleOrNull()
            ?: return invalid("requiere exactamente una anotación de método HTTP")
        val path = annotation.argument("path") as? String ?: ""

        val signature = function.asMemberOf(contract.asStarProjectedType())
        val result = signature.returnType?.expandedType() as? ParameterizedTypeName
        if (result == null || result.isNullable || result.rawType != KoreNames.OUTPUT ||
            result.typeArguments.size != 2 ||
            result.typeArguments[1] != KoreNames.NETWORK_ERROR
        ) {
            return invalid("debe devolver ${KoreNames.NETWORK_OUTPUT.simpleName}<T>")
        }
        val payload = result.typeArguments.first()

        val args = function.parameters.mapIndexed { index, parameter ->
            val name = parameter.name?.asString() ?: return invalid("requiere parámetros con nombre")
            val matching = parameterAnnotations.mapNotNull { (qualifiedName, kind) ->
                parameter.findAnnotation(qualifiedName)?.let { kind to it }
            }
            val (kind, binding) = matching.singleOrNull()
                ?: return invalid("el parámetro $name requiere exactamente una anotación HTTP de parámetro")
            val type = signature.parameterTypes[index]?.expandedType()
                ?: return invalid("no puede resolver el tipo de $name")
            if (parameter.isVararg) {
                return invalid("el parámetro $name no admite vararg")
            }
            if (kind == Kind.PATH && type.isNullable) {
                return invalid("@Path requiere un parámetro no nulo")
            }
            if (kind == Kind.URL &&
                (type.isNullable || type.rawClass()?.canonicalName !in setOf("kotlin.String", "io.ktor.http.Url"))
            ) {
                return invalid("@Url requiere un String o Url no nulo")
            }
            val httpName = (binding.argument("name") as? String).orEmpty().ifEmpty { name }
            if (kind == Kind.HEADER &&
                !headerName.matches(httpName)
            ) {
                return invalid("@Header tiene un nombre inválido: $httpName")
            }
            val repeated = kind == Kind.QUERY &&
                type.rawClass()?.canonicalName?.let { classNamed(it)?.isOrExtends("kotlin.collections.Iterable") } ==
                true
            RemoteParameterSpec(ParameterSpec.builder(name, type).build(), kind, httpName, repeated, type.isNullable)
        }

        val urls = args.count { it.kind == Kind.URL }
        if (urls > 1) {
            return invalid("admite un solo @Url")
        }
        if (urls == 1 && path.isNotEmpty()) {
            return invalid("@Url requiere una ruta vacía")
        }
        if (urls == 0 && path.isEmpty()) {
            return invalid("una ruta vacía requiere @Url")
        }
        if (path.startsWith('/')) {
            return invalid("requiere una ruta relativa a la URL base, sin / inicial")
        }
        if (scheme.containsMatchIn(path) || '?' in path || '#' in path ||
            remotePlaceholder.replace(path, "").any { it == '{' || it == '}' }
        ) {
            return invalid("requiere una ruta HTTP relativa con marcadores {nombre}")
        }

        val placeholders = remotePlaceholder.findAll(path).map { it.groupValues[1] }.toSet()
        val paths = args.filter { it.kind == Kind.PATH }
        if (paths.distinctBy { it.name }.size != paths.size) {
            return invalid("repite un nombre de @Path")
        }
        val missing = placeholders - paths.map { it.name }.toSet()
        if (missing.isNotEmpty()) {
            return invalid("tiene marcadores sin @Path: ${missing.joinToString()}")
        }
        val extra = paths.map { it.name }.toSet() - placeholders
        if (extra.isNotEmpty()) {
            return invalid("tiene @Path sin marcador: ${extra.joinToString()}")
        }

        val bodies = args.filter { it.kind == Kind.BODY }
        if (bodies.size > 1) {
            return invalid("admite un solo @Body")
        }
        if (bodies.isNotEmpty() && (method == "Get" || method == "Delete")) {
            return invalid("@$method no admite @Body")
        }

        val headers = function.findAnnotation(KoreNames.HTTP_HEADERS)?.strings("value").orEmpty().map { header ->
            val name = header.substringBefore(':')
            val value = header.substringAfter(':', "").trim(' ', '\t')
            if (':' !in header || !headerName.matches(name) ||
                value.any { (it < ' ' && it != '\t') || it == '\u007f' }
            ) {
                return invalid("tiene un @Headers mal formado: $header. Usa \"Nombre: valor\"")
            }
            name to value
        }

        val body = bodies.singleOrNull()?.parameter?.type
        val matchingBody = if (body == null) {
            emptyList()
        } else {
            mappers.filter { it.receiver == body.copy(nullable = false) && isSerializable(it.result) }
        }
        if (matchingBody.size >
            1
        ) {
            return invalid("tiene un @DtoMapper de cuerpo ambiguo: ${matchingBody.joinToString { it.signature }}")
        }
        val bodyMapper = matchingBody.singleOrNull()
        if (body != null && bodyMapper == null && !isSerializable(body)) {
            val type = body.rawClass()?.simpleName ?: "Cuerpo"
            val dto = "${type}Dto"
            val receiver = body.copy(nullable = false)
            return invalid(
                "requiere un @Body serializable. Declara @DtoMapper fun $receiver.to$dto(): $dto con retorno serializable",
            )
        }

        val response = if (payload == UNIT) null else response(payload, label, function) ?: return null
        val bodyWireType =
            bodyMapper?.result?.let { it.copy(nullable = it.isNullable || body?.isNullable == true) } ?: body
        return RemoteFunctionSpec(
            function.simpleName.asString(),
            result,
            method,
            path,
            headers,
            args,
            bodyMapper?.member,
            bodyWireType,
            response,
        )
    }

    private fun response(
        payload: TypeName,
        label: String,
        function: KSFunctionDeclaration,
    ): RemoteResponseSpec? {
        val element = (payload as? ParameterizedTypeName)?.takeIf { it.rawType == LIST }?.typeArguments?.singleOrNull()

        fun matching(target: TypeName) = mappers.filter {
            it.result == target.copy(nullable = false) && isSerializable(it.receiver)
        }
        val exact = matching(payload)
        val elementMatches = if (exact.isEmpty() && element != null) matching(element) else emptyList()
        val matches = exact.ifEmpty { elementMatches }
        val mapElements = elementMatches.isNotEmpty()
        if (matches.size > 1) {
            logger.error(
                "$label tiene un @DtoMapper de respuesta ambiguo: ${matches.joinToString { it.signature }}",
                function,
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
                                requireNotNull(element).isNullable || mapper.receiver.isNullable,
                        ),
                    ).copy(nullable = payload.isNullable)
            else -> mapper.receiver.copy(nullable = payload.isNullable || mapper.receiver.isNullable)
        }
        if (!isSerializable(wireType)) {
            val target = element ?: payload
            val name = target.rawClass()?.simpleName ?: "Respuesta"
            val dto = ClassName("", "${name}Dto")
            logger.error(
                "$label requiere una respuesta serializable. Declara @DtoMapper fun $dto.to$name(): ${target.copy(
                    nullable = false,
                )} con receptor serializable",
                function,
            )
            return null
        }
        return RemoteResponseSpec(
            wireType,
            mapper?.member,
            mapElements,
            element?.isNullable == true,
            payload.isNullable,
        )
    }

    private fun isSerializable(type: TypeName): Boolean {
        val name = type.rawClass()?.canonicalName ?: return false
        if (name in scalarTypes) {
            return true
        }
        val arguments = (type as? ParameterizedTypeName)?.typeArguments.orEmpty()
        val declaration = classNamed(name)
        return (
            name in collectionTypes || declaration?.classKind == ClassKind.ENUM_CLASS ||
                declaration?.findAnnotation(KoreNames.SERIALIZABLE) != null
        ) && arguments.all(::isSerializable)
    }

    private fun classNamed(name: String): KSClassDeclaration? =
        resolver.getClassDeclarationByName(resolver.getKSNameFromString(name))
}
