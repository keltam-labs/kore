package com.keltam.kore.speech.whisper

/** Archivo GGML multilingüe de Whisper con su tamaño exacto y SHA-256 hexadecimal. */
public data class WhisperModel(
    val url: String,
    val sizeBytes: Long,
    val sha256: String,
) {
    init {
        require(value = sizeBytes > 0) { "El tamaño del modelo debe ser positivo" }
        require(
            value = Regex(pattern = "[a-fA-F0-9]{64}").matches(input = sha256),
        ) { "El SHA-256 debe tener 64 dígitos hexadecimales" }
        require(
            value = url.startsWith(prefix = "https://") || url.startsWith(prefix = "http://"),
        ) { "La URL del modelo debe ser HTTP o HTTPS" }
    }
}

/**
 * Configuración del backend. Si [model] o [cacheDirectory] son nulos, se usan los valores
 * de la plataforma. La caché debe ser un directorio privado y escribible de la app.
 * [prompt] es una pista de vocabulario opcional para Whisper.
 */
public data class WhisperConfig(
    val model: WhisperModel? = null,
    val cacheDirectory: String? = null,
    val prompt: String = "",
) {
    init {
        require(
            value = cacheDirectory == null || cacheDirectory.isNotBlank(),
        ) { "El directorio de caché debe tener una ruta" }
    }
}

private const val MODELS = "https://huggingface.co/ggerganov/whisper.cpp/resolve"

internal val smallModel = WhisperModel(
    url = "$MODELS/c521a4b02f422512d734391fdf08bb08c0862f68/ggml-small-q5_1.bin",
    sizeBytes = 190_085_487L,
    sha256 = "ae85e4a935d7a567bd102fe55afc16bb595bdb618e11b2fc7591bc08120411bb",
)

internal val turboModel = WhisperModel(
    url = "$MODELS/98aa99a0a9db05ae2342309f5096248665f7cba3/ggml-large-v3-turbo-q5_0.bin",
    sizeBytes = 574_041_195L,
    sha256 = "394221709cd5ad1f40c46e6031ca61bce88931e6e088c188294c6d5a55ffa7e2",
)
