package com.gucodero.kore.compiler.model

import com.squareup.kotlinpoet.ClassName
import com.squareup.kotlinpoet.MemberName

/** Una interfaz `@Api` de Ktorfit, con el nombre de su `Ktorfit` si no es la instancia por defecto. */
internal data class ApiSpec(
    val api: ClassName,
    val ktorfit: String?,
) {
    /** La función que genera Ktorfit para crearla, en su paquete: `Ktorfit.create<Interfaz>()`. */
    val createFunction: MemberName get() = MemberName(api.packageName, "create${api.simpleName}")
}

/** Una función que crea un cliente: la instancia por defecto si [name] es nulo, o la de ese nombre. Sus [params] se piden a Koin. */
internal data class ClientInstanceSpec(
    val function: MemberName,
    val name: String?,
    val params: List<InjectedParamSpec>,
)

/** Una `@Api` ([api], su nombre calificado) que pide la instancia de Ktorfit [name] (`null`, la por defecto). */
internal data class KtorfitRequirement(val api: String, val name: String?)

/**
 * Las instancias de Ktorfit de una feature, que van en su `@KtorfitManifest`: las que declara ([provided]) y las que
 * piden sus `@Api` sin declararlas ([required]). `null` es la instancia por defecto.
 */
internal data class KtorfitManifestSpec(
    val provided: List<String?>,
    val required: List<KtorfitRequirement>,
)

/** Una instancia declarada: su nombre (`null`, la por defecto) y dónde, una función o el `@KoreModule` de una feature. */
internal data class ProvidedInstance(val name: String?, val origin: String)

/**
 * Si cada `@Api` tiene su `Ktorfit`: revisa las instancias contra lo que piden las `@Api` y devuelve los problemas
 * (vacío si todo cuadra).
 *
 * - En una feature, [checkFeature] solo revisa lo propio. Lo que sus `@Api` piden y la feature no declara no es un
 *   error: va a su manifiesto ([requirementsOf]) y lo valida la app.
 * - En la app, [checkApp] reúne sus registros y los de las dependencias que aparecen en pistas o manifiestos. Una
 *   `@Api` puede usar una instancia de cualquier módulo cargado, y ningún nombre puede repetirse.
 */
internal object KtorfitWiring {

    sealed interface Problem {
        /** Más de una instancia con el mismo [name]. */
        data class DuplicateName(val name: String, val origins: List<String>) : Problem

        /** Más de una instancia por defecto. */
        data class MultipleDefaults(val origins: List<String>) : Problem

        /** Una `@Api` pide una instancia que no existe; [module] es la feature que la pide, o `null` si es de la app. */
        data class MissingInstance(val requirement: KtorfitRequirement, val module: String?) : Problem
    }

    /** Lo propio de una feature: instancias repetidas. Lo que falte lo valida la app. */
    fun checkFeature(instances: List<ProvidedInstance>): List<Problem> = duplicates(instances)

    /** Las `@Api` de una feature que piden una instancia que la feature no declara. */
    fun requirementsOf(instances: List<ProvidedInstance>, apis: List<ApiSpec>): List<KtorfitRequirement> {
        val available = instances.map { it.name }.toSet()
        return apis.filter { it.ktorfit !in available }
            .map { KtorfitRequirement(api = it.api.canonicalName, name = it.ktorfit) }
            .sortedBy { it.api }
    }

    /** La app: sus instancias y las de cada feature son un solo conjunto, y cada `@Api` tiene que encontrar la suya. */
    fun checkApp(
        instances: List<ProvidedInstance>,
        apis: List<ApiSpec>,
        manifests: List<KoreManifestSpec>,
        hints: List<ModuleHint> = emptyList(),
    ): List<Problem> {
        val provided = instances + hints.flatMap { it.provided }.distinct() + manifests.flatMap { manifest ->
            manifest.ktorfit?.provided.orEmpty().map { ProvidedInstance(it, manifest.module.canonicalName) }
        }
        val required = requirementsOf(instances, apis).map { RequiredInstance(it, null) } +
            hints.flatMap { it.required }.distinct() +
            manifests.sortedBy { it.module.canonicalName }.flatMap { manifest ->
                manifest.ktorfit?.required.orEmpty().sortedBy { it.api }.map {
                    RequiredInstance(it, manifest.module.canonicalName)
                }
            }
        return checkApp(provided, required)
    }

    /** Valida registros ya reunidos, también cuando vienen de pistas de varias dependencias. */
    private fun checkApp(provided: List<ProvidedInstance>, required: List<RequiredInstance>): List<Problem> {
        val available = provided.map { it.name }.toSet()
        return duplicates(provided) + required.filter { it.requirement.name !in available }.map {
            Problem.MissingInstance(it.requirement, it.origin)
        }
    }

    private fun duplicates(instances: List<ProvidedInstance>): List<Problem> =
        duplicateInstances(instances).map { (name, origins) ->
            if (name == null) Problem.MultipleDefaults(origins) else Problem.DuplicateName(name, origins)
        }
}

/** Los nombres de instancia repetidos, con sus orígenes y el registro por defecto primero. */
internal fun duplicateInstances(instances: List<ProvidedInstance>): List<Pair<String?, List<String>>> =
    instances.groupBy({ it.name }, { it.origin })
        .filterValues { it.size > 1 }
        .toList()
        .sortedBy { (name, _) -> name.orEmpty() }
