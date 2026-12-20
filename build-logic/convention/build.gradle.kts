plugins {
    `kotlin-dsl`
}

group = "com.keltam.kore.buildlogic"

/**
 * Resolves a plugin dependency from its catalog alias using the marker artifact
 * (`<id>:<id>.gradle.plugin:<version>`).
 */
fun Provider<PluginDependency>.asDependency(): Provider<String> =
    map { "${it.pluginId}:${it.pluginId}.gradle.plugin:${it.version.requiredVersion}" }

// The main build loads these compileOnly plugins with `apply false` in its root build.gradle.kts.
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
