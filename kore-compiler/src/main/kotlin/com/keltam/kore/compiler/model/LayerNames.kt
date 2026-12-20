package com.keltam.kore.compiler.model

/** Layer naming conventions independent of KSP. */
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
            it.endsWith(suffix = suffix) && it.length > suffix.length
        }?.removeSuffix(suffix = suffix)
}

/** A type and its arguments. [className] is absent for types that do not represent a class. */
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

    /** Local classes in the type, including those inside nested wrappers. */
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
