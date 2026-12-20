import com.keltam.kore.gradle.NamedArgumentsPlugin

// El JAR debe existir cuando Spotless resuelve su configuración separada, incluso con la caché de configuración.
// El build incluido sustituye las mismas coordenadas en ambos classpaths. El motor lo aporta Spotless.
buildscript { dependencies { classpath("com.keltam.kore:kore-ktlint-rules:local") { isTransitive = false } } }

// Los plugins se cargan una sola vez aquí; cada módulo los aplica por sus convention plugins (build-logic).
plugins {
    base
    id("com.keltam.kore") apply false
    alias(libs.plugins.spotless)
    alias(libs.plugins.kotlin.multiplatform) apply false
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.kotlin.serialization) apply false
    alias(libs.plugins.android.kotlin.multiplatform.library) apply false
    alias(libs.plugins.compose.multiplatform) apply false
    alias(libs.plugins.compose.compiler) apply false
    alias(libs.plugins.ksp) apply false
}

val kotlinExclusions = arrayOf(
    "**/.gradle/**",
    "**/.kotlin/**",
    "**/node_modules/**",
    "site/src/data/generated/**",
    "cli/**",
)

fun kotlinFiles(pattern: String): FileTree {
    val sourceRoot = Regex("""(?:^|/)src/[^/]+/(?:kotlin|java)/""")
    return fileTree(projectDir) {
        include(pattern)
        exclude(*kotlinExclusions)
        // Dentro de src/ también puede haber paquetes llamados build o generated.ksp.
        exclude {
            it.isDirectory &&
                (it.name == "build" || it.path.endsWith("/generated/ksp") || it.path == "generated/ksp") &&
                !sourceRoot.containsMatchIn(it.path)
        }
    }
}

val koreRules = listOf("com.keltam.kore:kore-ktlint-rules:local")
val ktlintVersion = libs.versions.ktlint
    .get()

spotless {
    kotlin {
        target(kotlinFiles("**/*.kt"))
        ktlint(ktlintVersion)
            .customRuleSets(koreRules)
            .setEditorConfigPath(".editorconfig")
    }
    kotlinGradle {
        target(kotlinFiles("**/*.kts"))
        ktlint(ktlintVersion)
            .customRuleSets(koreRules)
            .setEditorConfigPath(".editorconfig")
    }
}

// Las librerías y las fixtures solo necesitan E3. La demo lo recibe de com.keltam.kore.
subprojects {
    listOf("kore.kmp-library", "kore.jvm-library", "kore.kmp-fixture").forEach { convention ->
        pluginManager.withPlugin(convention) { pluginManager.apply(NamedArgumentsPlugin::class.java) }
    }
}
project(":samples:desktop:navigation:routes") {
    pluginManager.withPlugin("org.jetbrains.kotlin.jvm") { pluginManager.apply(NamedArgumentsPlugin::class.java) }
}

// La demo puede usar el plugin y probar los módulos de este checkout sin publicar los artefactos.
allprojects {
    configurations.configureEach {
        resolutionStrategy.dependencySubstitution {
            substitute(module("com.keltam.kore:kore")).using(project(":kore"))
            substitute(module("com.keltam.kore:kore-annotations")).using(project(":kore-annotations"))
            substitute(module("com.keltam.kore:kore-spec")).using(project(":kore-spec"))
            substitute(module("com.keltam.kore:kore-output")).using(project(":kore-output"))
            substitute(module("com.keltam.kore:kore-sync")).using(project(":kore-sync"))
            substitute(module("com.keltam.kore:kore-compose")).using(project(":kore-compose"))
            substitute(module("com.keltam.kore:kore-navigation")).using(project(":kore-navigation"))
            substitute(module("com.keltam.kore:kore-driver")).using(project(":kore-driver"))
            substitute(module("com.keltam.kore:kore-mcp")).using(project(":kore-mcp"))
            substitute(module("com.keltam.kore:kore-networking")).using(project(":kore-networking"))
            substitute(module("com.keltam.kore:kore-compiler")).using(project(":kore-compiler"))
            substitute(module("com.keltam.kore:kore-test")).using(project(":kore-test"))
        }
    }
}

// Los selectores de tareas de la raíz no recorren los builds incluidos.
val koreGradlePlugin = gradle.includedBuild("kore-gradle-plugin")
tasks.named("build") { dependsOn(koreGradlePlugin.task(":build")) }
tasks.register("publishToMavenLocal") { dependsOn(koreGradlePlugin.task(":publishToMavenLocal")) }
tasks.register("publish") { dependsOn(koreGradlePlugin.task(":publish")) }

// CI and the site scripts build and test the selected steps in a single Gradle invocation.
if (providers
        .gradleProperty("kore.tutorial")
        .orNull == "true"
) {
    val selection = providers
        .gradleProperty("kore.tutorial.step")
        .orNull
    val steps = project(":tutorial").childProjects
    val selected = if (selection == null) {
        steps.values
    } else {
        listOf(
            requireNotNull(steps[selection]) { "Unknown tutorial step: $selection" },
        )
    }
    tasks.register("tutorialTest") {
        dependsOn(
            selected.flatMap { step ->
                step.childProjects.values
                    .map { "${it.path}:test" }
            },
        )
    }
}
