package com.keltam.kore.navigation

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.SerialKind
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

private val scheme = Regex("^[a-zA-Z][a-zA-Z0-9+.-]*:")
private val authority = Regex("^//[^/]*")
private const val HEX = "0123456789ABCDEF"

internal class DeepLinkUrl(
    url: String,
) {
    private val address = url.substringBefore('#')
    private val protocol = scheme
        .find(address)
        ?.value
        ?.dropLast(1)
        ?.lowercase()
    private val pathAndAuthority = scheme.replaceFirst(address.substringBefore('?'), "")
    private val urlAuthority = authority.find(pathAndAuthority)?.value.orEmpty()
    private val pathname = pathAndAuthority.removePrefix(urlAuthority)
    val path = (
        if (protocol == null || protocol == "http" || protocol == "https") {
            pathname
        } else {
            val hostAndPort = urlAuthority.removePrefix("//").substringAfterLast('@')
            val host = if (hostAndPort.startsWith('[')) {
                hostAndPort.take(hostAndPort.indexOf(']') + 1)
            } else {
                hostAndPort.substringBefore(':')
            }
            host + pathname
        }
    ).removePrefix("/").split('/')
    val query = address.substringAfter('?', "")
}

@OptIn(ExperimentalSerializationApi::class)
internal class DeepLinkPattern(
    val destination: KoreDestination,
    val pattern: String,
) {
    private val segments = pattern.split('/')
    private val fields = segments.map { it.takeIf { segment -> segment.startsWith('{') }?.removeSurrounding("{", "}") }
    val shape = segments.zip(fields).joinToString("/") { (segment, field) -> if (field == null) segment else "{}" }
    val specificity = fields.joinToString("") { if (it == null) "1" else "0" }

    fun matches(path: List<String>): Boolean = path.size == segments.size && segments.indices.all { index ->
        val decoded = runCatching { decodeComponent(path[index]) }.getOrNull()
        if (fields[index] == null) {
            decoded == segments[index]
        } else {
            decoded == null || decoded.isLinkSegment()
        }
    }

    fun arguments(url: DeepLinkUrl): JsonObject {
        val values = mutableMapOf<String, JsonElement>()
        fields.forEachIndexed { index, field ->
            if (field != null) {
                values[field] = argument(field, decodeComponent(url.path[index]))
            }
        }
        for (part in url.query.split('&').filter { it.isNotEmpty() }) {
            val field = decodeComponent(part.substringBefore('=').replace('+', ' '))
            val descriptor = destination.routeDescriptor
            if (descriptor != null && descriptor.getElementIndex(field) < 0) {
                continue
            }
            require(field.isNotEmpty()) { "La query contiene un nombre de argumento vacío" }
            require(field !in values) { "El argumento '$field' aparece más de una vez" }
            values[field] = if ('=' in part) {
                argument(field, decodeComponent(part.substringAfter('=').replace('+', ' ')))
            } else {
                JsonNull
            }
        }
        return JsonObject(values)
    }

    fun url(
        arguments: JsonObject,
        queryArguments: JsonObject,
    ): String? {
        val path = segments
            .mapIndexed { index, segment ->
                val field = fields[index] ?: return@mapIndexed segment
                val value = arguments[field] ?: return null
                if (value == JsonNull) {
                    return null
                }
                val text = value.linkText()
                if (!text.isLinkSegment()) {
                    return null
                }
                encodeComponent(text)
            }.joinToString(
                "/",
                prefix = "/",
            )
        val query = queryArguments.entries.filter { it.key !in fields }.joinToString("&") { (key, value) ->
            val name = encodeComponent(key)
            if (value == JsonNull) name else "$name=${encodeComponent(value.linkText())}"
        }
        return if (query.isEmpty()) path else "$path?$query"
    }

    private fun argument(
        name: String,
        text: String,
    ): JsonElement {
        val descriptor = destination.routeDescriptor
        val index = descriptor?.getElementIndex(name) ?: -1
        var field = if (index >= 0) descriptor?.getElementDescriptor(index) else null
        while (field != null && field.isInline) field = field.getElementDescriptor(0)
        return when (field?.kind) {
            null, PrimitiveKind.STRING, PrimitiveKind.CHAR, SerialKind.ENUM -> JsonPrimitive(text)
            PrimitiveKind.BOOLEAN -> JsonPrimitive(
                requireNotNull(text.toBooleanStrictOrNull()) {
                    "El argumento '$name' debe ser true o false"
                },
            )
            PrimitiveKind.BYTE, PrimitiveKind.SHORT, PrimitiveKind.INT, PrimitiveKind.LONG,
            PrimitiveKind.FLOAT, PrimitiveKind.DOUBLE,
            -> {
                val value = Json.parseToJsonElement(text)
                require(
                    value is JsonPrimitive && !value.isString && value !== JsonNull && text.toDoubleOrNull() != null,
                ) {
                    "El argumento '$name' debe ser un número"
                }
                value
            }
            else -> Json.parseToJsonElement(text)
        }
    }
}

private fun String.isLinkSegment(): Boolean = isNotEmpty() && this != "." && this != ".."

private fun JsonElement.linkText(): String = if (this is JsonPrimitive) content else toString()

private fun encodeComponent(value: String): String = buildString {
    for (byte in value.encodeToByteArray()) {
        val code = byte.toInt() and 255
        val char = code.toChar()
        if (char in 'a'..'z' || char in 'A'..'Z' || char in '0'..'9' || char in "-._~") {
            append(char)
        } else {
            append('%')
            append(HEX[code shr 4])
            append(HEX[code and 15])
        }
    }
}

private fun decodeComponent(value: String): String {
    if ('%' !in value) {
        return value
    }
    val bytes = value.encodeToByteArray()
    var read = 0
    var write = 0
    while (read < bytes.size) {
        val byte = bytes[read++]
        bytes[write++] = if (byte.toInt() == '%'.code) {
            require(read + 1 < bytes.size) { "Codificación URL incompleta" }
            val high = bytes[read++].toInt().toChar().digitToIntOrNull(16)
            val low = bytes[read++].toInt().toChar().digitToIntOrNull(16)
            require(high != null && low != null) { "Codificación URL inválida" }
            (high * 16 + low).toByte()
        } else {
            byte
        }
    }
    return bytes.decodeToString(
        endIndex = write,
        throwOnInvalidSequence = true,
    )
}
