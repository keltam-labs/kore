package com.keltam.kore.compiler.model

import com.squareup.kotlinpoet.ClassName
import com.squareup.kotlinpoet.MemberName
import com.squareup.kotlinpoet.TypeName

/** Un registro de Koin y la llamada que crea su instancia, con argumentos pedidos a Koin. */
internal data class DefinitionSpec(
    val kind: Kind,
    val type: TypeName,
    val creation: Creation,
    val params: List<InjectedParamSpec> = emptyList(),
    val binds: List<ClassName> = emptyList(),
    val name: String? = null,
    val queued: QueuedRepositorySpec? = null,
) {
    enum class Kind(
        val dsl: String,
    ) {
        SINGLE(dsl = "single"),
        FACTORY(dsl = "factory"),
    }

    sealed interface Creation {
        val qualifiedName: String

        data class Constructor(
            val type: ClassName,
        ) : Creation {
            override val qualifiedName: String get() = type.canonicalName
        }

        data class Function(
            val member: MemberName,
        ) : Creation {
            override val qualifiedName: String get() = member.canonicalName
        }
    }
}
