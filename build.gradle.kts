// Los plugins se cargan una sola vez aquí; cada módulo los aplica por sus convention plugins (build-logic).
plugins {
    base
    alias(libs.plugins.kotlin.multiplatform) apply false
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.kotlin.serialization) apply false
    alias(libs.plugins.android.kotlin.multiplatform.library) apply false
    alias(libs.plugins.compose.multiplatform) apply false
    alias(libs.plugins.compose.compiler) apply false
    alias(libs.plugins.ksp) apply false
}

// La demo puede usar el plugin y probar los módulos de este checkout sin publicar los artefactos.
allprojects {
    configurations.configureEach {
        resolutionStrategy.dependencySubstitution {
            substitute(module("com.gucodero.kore:kore")).using(project(":kore"))
            substitute(module("com.gucodero.kore:kore-annotations")).using(project(":kore-annotations"))
            substitute(module("com.gucodero.kore:kore-output")).using(project(":kore-output"))
            substitute(module("com.gucodero.kore:kore-sync")).using(project(":kore-sync"))
            substitute(module("com.gucodero.kore:kore-compose")).using(project(":kore-compose"))
            substitute(module("com.gucodero.kore:kore-navigation")).using(project(":kore-navigation"))
            substitute(module("com.gucodero.kore:kore-driver")).using(project(":kore-driver"))
            substitute(module("com.gucodero.kore:kore-mcp")).using(project(":kore-mcp"))
            substitute(module("com.gucodero.kore:kore-ktorfit")).using(project(":kore-ktorfit"))
            substitute(module("com.gucodero.kore:kore-networking")).using(project(":kore-networking"))
            substitute(module("com.gucodero.kore:kore-compiler")).using(project(":kore-compiler"))
            substitute(module("com.gucodero.kore:kore-test")).using(project(":kore-test"))
        }
    }
}

// Los selectores de tareas de la raíz no recorren los builds incluidos.
val koreGradlePlugin = gradle.includedBuild("kore-gradle-plugin")
tasks.named("build") { dependsOn(koreGradlePlugin.task(":build")) }
tasks.register("publishToMavenLocal") { dependsOn(koreGradlePlugin.task(":publishToMavenLocal")) }
tasks.register("publish") { dependsOn(koreGradlePlugin.task(":publish")) }

// CI y los scripts del sitio usan una sola ejecución para compilar y probar los pasos elegidos.
if (providers.gradleProperty("kore.tutorial").orNull == "true") {
    val selection = providers.gradleProperty("kore.tutorial.step").orNull
    val steps = project(":tutorial").childProjects
    val selected = if (selection == null) steps.values else listOf(
        requireNotNull(steps[selection]) { "Paso del tutorial desconocido: $selection" },
    )
    tasks.register("tutorialTest") {
        dependsOn(selected.flatMap { step ->
            step.childProjects.values.map { "${it.path}:test" }
        })
    }
}
