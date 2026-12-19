package com.keltam.kore.compiler.model

/** Las convenciones de nombre de las capas, independientes de KSP. */
internal object LayerNames {
    fun useCaseBase(name: String): String? = baseBefore(name, "UC")

    fun repositoryInterface(name: String): String? = baseBefore(name, "RepositoryImpl")?.plus("Repository")

    fun isDataSourceAnnotation(name: String): Boolean = name.endsWith("DS")

    fun matchesDataSource(
        name: String,
        annotation: String,
    ): Boolean = name.endsWith(annotation)

    fun params(base: String): String = "${base}Params"

    fun result(base: String): String = "${base}Result"

    private fun baseBefore(
        name: String,
        suffix: String,
    ): String? = name.takeIf { it.endsWith(suffix) && it.length > suffix.length }?.removeSuffix(suffix)
}

/** Un tipo y sus argumentos. [className] falta si el tipo no representa una clase. */
internal data class UseCaseType(
    val className: String? = null,
    val packageName: String? = null,
    val enclosingClasses: List<String> = emptyList(),
    val arguments: List<UseCaseType> = emptyList(),
) {
    fun ownClass(
        packageName: String,
        useCase: String,
    ): String? = className?.takeIf { this.packageName == packageName && useCase !in enclosingClasses }

    /** Las clases propias que aparecen en el tipo, incluso dentro de varios envoltorios. */
    fun ownClasses(
        packageName: String,
        useCase: String,
    ): Set<String> = (
        listOfNotNull(ownClass(packageName, useCase)) +
            arguments.flatMap { it.ownClasses(packageName, useCase) }
    ).toSet()
}
