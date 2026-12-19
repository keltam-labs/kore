package com.keltam.kore.compiler.model

/** Las convenciones de nombre de las capas, independientes de KSP. */
internal object LayerNames {
    fun useCaseBase(name: String): String? = baseBefore(
        name = name,
        suffix = "UC",
    )

    fun repositoryInterface(name: String): String? = baseBefore(
        name = name,
        suffix = "RepositoryImpl",
    )?.plus(other = "Repository")

    fun isDataSourceAnnotation(name: String): Boolean = name.endsWith(suffix = "DS")

    fun matchesDataSource(
        name: String,
        annotation: String,
    ): Boolean = name.endsWith(suffix = annotation)

    fun params(base: String): String = "${base}Params"

    fun result(base: String): String = "${base}Result"

    private fun baseBefore(
        name: String,
        suffix: String,
    ): String? = name
        .takeIf {
            it.endsWith(
                suffix = suffix,
            ) && it.length > suffix.length
        }?.removeSuffix(suffix = suffix)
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
        listOfNotNull(
            element = ownClass(
                packageName = packageName,
                useCase = useCase,
            ),
        ) +
            arguments.flatMap {
                it.ownClasses(
                    packageName = packageName,
                    useCase = useCase,
                )
            }
    ).toSet()
}
