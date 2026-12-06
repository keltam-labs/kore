package com.gucodero.kore.gradle

import org.gradle.api.DefaultTask
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.FileSystemOperations
import org.gradle.api.provider.Property
import org.gradle.api.tasks.CacheableTask
import org.gradle.api.tasks.Input
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.TaskAction
import javax.inject.Inject

@CacheableTask
abstract class GenerateKoreStart : DefaultTask() {
    @get:Input
    abstract val packageName: Property<String>

    @get:OutputDirectory
    abstract val outputDirectory: DirectoryProperty

    @get:Inject
    protected abstract val fileSystem: FileSystemOperations

    @TaskAction
    fun generate() {
        val segments = packageName.get().split('.')
        require(segments.all { it.isNotBlank() && it.none { char -> char in "/\\`" || char.isISOControl() } }) {
            "kore.package no es un paquete válido: ${packageName.get()}"
        }
        val kotlinPackage = segments.joinToString(".") { "`$it`" }

        // Quita el archivo del paquete anterior si cambió la configuración.
        val output = outputDirectory.get().asFile
        fileSystem.delete { it.delete(output) }
        val directory = output.resolve(segments.joinToString("/"))
        directory.mkdirs()
        directory.resolve("KoreStart.kt").writeText(
            """
            // Generado por Kore (kore-gradle-plugin). No editar.
            package $kotlinPackage

            import org.koin.core.KoinApplication
            import org.koin.core.context.startKoin
            import org.koin.dsl.KoinAppDeclaration

            /**
             * Aplica [config] antes de cargar [koreModules]. Los módulos adicionales de [config]
             * también se cargan primero. Si comparten una clave con Kore, gana la definición de Kore
             * o falla el arranque con allowOverride(false). Para reemplazarla, usa loadKoinModules(…)
             * después del arranque o llama a [startKoin] y carga el reemplazo al final.
             */
            public fun startKore(config: KoinAppDeclaration): KoinApplication = startKoin {
                config()
                modules(koreModules)
            }

            /** Arranca Koin con los módulos generados por Kore. */
            public fun startKore(): KoinApplication = startKore {}
            """.trimIndent() + "\n",
        )
    }
}
