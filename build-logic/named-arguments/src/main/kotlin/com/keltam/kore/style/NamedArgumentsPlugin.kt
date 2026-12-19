@file:OptIn(ExperimentalCompilerApi::class)

package com.keltam.kore.style

import org.jetbrains.kotlin.compiler.plugin.AbstractCliOption
import org.jetbrains.kotlin.compiler.plugin.CliOption
import org.jetbrains.kotlin.compiler.plugin.CommandLineProcessor
import org.jetbrains.kotlin.compiler.plugin.CompilerPluginRegistrar
import org.jetbrains.kotlin.compiler.plugin.ExperimentalCompilerApi
import org.jetbrains.kotlin.config.CompilerConfiguration
import org.jetbrains.kotlin.config.CompilerConfigurationKey
import org.jetbrains.kotlin.fir.FirSession
import org.jetbrains.kotlin.fir.analysis.checkers.expression.ExpressionCheckers
import org.jetbrains.kotlin.fir.analysis.extensions.FirAdditionalCheckersExtension
import org.jetbrains.kotlin.fir.extensions.FirExtensionRegistrar
import org.jetbrains.kotlin.fir.extensions.FirExtensionRegistrarAdapter
import java.io.File

private const val ID = "com.keltam.kore.named-arguments"
private val output = CompilerConfigurationKey.create<String>("fixOutput")

class NamedArgumentsCommandLineProcessor : CommandLineProcessor {
    override val pluginId = ID

    override val pluginOptions = listOf(
        CliOption(
            "fixOutput",
            "<ruta>",
            "Inserciones de E3",
            required = false,
        ),
    )

    override fun processOption(
        option: AbstractCliOption,
        value: String,
        configuration: CompilerConfiguration,
    ) {
        require(option.optionName == "fixOutput" && value.isNotBlank())
        configuration.put(output, value)
    }
}

class NamedArgumentsCompilerPluginRegistrar : CompilerPluginRegistrar() {
    override val pluginId = ID

    override val supportsK2 = true

    override fun ExtensionStorage.registerExtensions(configuration: CompilerConfiguration) {
        val fixes = configuration[output]?.let { Fixes(File(it)) }
        if (fixes != null) {
            registerDisposable { fixes.flush() }
        }
        FirExtensionRegistrarAdapter.registerExtension(Registrar(fixes))
    }
}

private class Registrar(
    private val fixes: Fixes?,
) : FirExtensionRegistrar() {
    override fun ExtensionRegistrarContext.configurePlugin() {
        registerDiagnosticContainers(E3)
        val createCheckers = { session: FirSession ->
            object : FirAdditionalCheckersExtension(session) {
                override val expressionCheckers = object : ExpressionCheckers() {
                    override val callCheckers = setOf(NamedArgumentsChecker(fixes))
                }
            }
        }
        +createCheckers
    }
}
