package com.keltam.kore.sample.notes

import com.keltam.kore.ResourceState
import com.keltam.kore.sample.notes.domain.Note
import com.keltam.kore.unwrapOrNull
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder

/** Representación del recurso para el driver, sin exponer la excepción de carga. */
internal object NotesResourceSerializer : KSerializer<ResourceState<List<Note>>> {
    @Serializable
    private enum class Variant {
        @SerialName("none")
        None,

        @SerialName("loading")
        Loading,

        @SerialName("success")
        Success,

        @SerialName("loadMore")
        LoadMore,

        @SerialName("error")
        Error,
    }

    @Serializable
    private data class Snapshot(
        val variant: Variant,
        val data: List<Note>? = null,
        val message: String? = null,
    )

    override val descriptor: SerialDescriptor = Snapshot.serializer().descriptor

    override fun serialize(
        encoder: Encoder,
        value: ResourceState<List<Note>>,
    ) {
        val variant = when (value) {
            ResourceState.None -> Variant.None
            is ResourceState.Loading -> Variant.Loading
            is ResourceState.Success -> Variant.Success
            is ResourceState.LoadMore -> Variant.LoadMore
            is ResourceState.Error -> Variant.Error
        }
        encoder.encodeSerializableValue(
            Snapshot.serializer(),
            Snapshot(variant, value.unwrapOrNull(), (value as? ResourceState.Error)?.error),
        )
    }

    override fun deserialize(decoder: Decoder): ResourceState<List<Note>> {
        val snapshot = decoder.decodeSerializableValue(Snapshot.serializer())
        return when (snapshot.variant) {
            Variant.None -> ResourceState.None
            Variant.Loading -> ResourceState.Loading()
            Variant.Success -> ResourceState.Success(requireNotNull(snapshot.data))
            Variant.LoadMore -> ResourceState.LoadMore(requireNotNull(snapshot.data))
            Variant.Error -> ResourceState.Error(snapshot.data, requireNotNull(snapshot.message))
        }
    }
}
