plugins {
    `kotlin-dsl`
}

group = "com.keltam.kore.buildlogic"

/**
 * La dependencia de un plugin a partir de su alias del catálogo, por su marcador
 * (`<id>:<id>.gradle.plugin:<versión>`).
 */
fun Provider<PluginDependency>.asDependency(): Provider<String> =
    map { "${it.pluginId}:${it.pluginId}.gradle.plugin:${it.version.requiredVersion}" }

// compileOnly: los plugins los carga el build principal (`apply false` en su build.gradle.kts raíz).
dependencies {
    compileOnly(
        libs.plugins.kotlin.multiplatform
            .asDependency(),
    )
    compileOnly(
        libs.plugins.kotlin.jvm
            .asDependency(),
    )
    compileOnly(
        libs.plugins.android.kotlin.multiplatform.library
            .asDependency(),
    )
}

gradlePlugin {
    plugins {
        register("namedArguments") {
            id = "kore.named-arguments"
            implementationClass = "NamedArgumentsPlugin"
        }
        register("kmpLibrary") {
            id = "kore.kmp-library"
            implementationClass = "KmpLibraryConventionPlugin"
        }
        register("kmpFixture") {
            id = "kore.kmp-fixture"
            implementationClass = "KmpFixtureConventionPlugin"
        }
        register("jvmLibrary") {
            id = "kore.jvm-library"
            implementationClass = "JvmLibraryConventionPlugin"
        }
        register("publish") {
            id = "kore.publish"
            implementationClass = "PublishConventionPlugin"
        }
    }
}
