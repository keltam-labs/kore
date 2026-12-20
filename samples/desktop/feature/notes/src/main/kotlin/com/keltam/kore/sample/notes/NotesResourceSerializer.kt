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

/** Exposes the resource to the driver without leaking the exception that caused a load failure. */
internal object NotesResourceSerializer : KSerializer<ResourceState<List<Note>>> {
    @Serializable
    private enum class Variant {
        @SerialName(value = "none")
        None,

        @SerialName(value = "loading")
        Loading,

        @SerialName(value = "success")
        Success,

        @SerialName(value = "loadMore")
        LoadMore,

        @SerialName(value = "error")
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
            serializer = Snapshot.serializer(),
            value = Snapshot(
                variant = variant,
                data = value.unwrapOrNull(),
                message = (value as? ResourceState.Error)?.error,
            ),
        )
    }

    override fun deserialize(decoder: Decoder): ResourceState<List<Note>> {
        val snapshot = decoder.decodeSerializableValue(deserializer = Snapshot.serializer())
        return when (snapshot.variant) {
            Variant.None -> ResourceState.None
            Variant.Loading -> ResourceState.Loading()
            Variant.Success -> ResourceState.Success(data = requireNotNull(value = snapshot.data))
            Variant.LoadMore -> ResourceState.LoadMore(data = requireNotNull(value = snapshot.data))
            Variant.Error -> ResourceState.Error(
                data = snapshot.data,
                error = requireNotNull(value = snapshot.message),
            )
        }
    }
}
