import org.gradle.api.artifacts.component.ModuleComponentIdentifier
import org.gradle.api.artifacts.result.ResolvedDependencyResult
import org.gradle.api.artifacts.result.UnresolvedDependencyResult
import org.jetbrains.kotlin.gradle.tasks.KotlinCompilationTask

plugins {
    id("kore.kmp-library")
    alias(libs.plugins.ksp)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.compose.multiplatform)
    alias(libs.plugins.compose.compiler)
}

description = "Kore: componentes y ViewModel del chat del agente"

kotlin {
    sourceSets {
        commonMain {
            kotlin.srcDir("build/generated/ksp/metadata/commonMain/kotlin")
        }
        commonMain.dependencies {
            api(project(":kore"))
            // KoreDriver usa KoreNavigation. KoreNavHost usa Navigation Compose y el interactor
            // OnNavigation de kore-compose, que recoge comandos sin invocar Material3.
            // ModalBottomSheet y su estado solo se cargan si la app usa esos substates y aporta Material3.
            api(project(":kore-agent")) {
                exclude(group = "org.jetbrains.compose.material3")
                exclude(group = "androidx.compose.material3")
            }
            api(libs.compose.foundation)
            implementation(libs.koin.compose.viewmodel)
        }
        commonTest.dependencies {
            implementation(project(":kore-test"))
        }
        val desktopTest by getting {
            dependencies {
                implementation(compose.desktop.currentOs) {
                    exclude(group = "org.jetbrains.compose.material")
                    exclude(group = "androidx.compose.material")
                }
                implementation(libs.compose.ui.test)
            }
        }
    }
}

dependencies {
    add("kspCommonMainMetadata", project(":kore-compiler"))
}

ksp {
    arg("kore.app", "false")
    arg("kore.moduleId", "com.gucodero.kore.agent.ui.AgentChatKore")
}

tasks.configureEach {
    // Compilaciones, otras tareas de KSP y los sources.jar publicados leen lo que genera KSP en commonMain.
    val readsGenerated = this is KotlinCompilationTask<*> || name.startsWith("ksp") || name.endsWith("ourcesJar")
    if (name != "kspCommonMainKotlinMetadata" && readsGenerated) {
        dependsOn("kspCommonMainKotlinMetadata")
    }
}

// Las pruebas de interfaz de este módulo corren únicamente en escritorio.
tasks.matching { it.name.startsWith("checkComposeUiTestConfiguration") }.configureEach { enabled = false }

// Las compilaciones main de los targets publicados y desktopTest son las que se verifican.
val checkedClasspaths = kotlin.targets.flatMap { target ->
    target.compilations.filter { compilation ->
        compilation.name == "main" || (target.name == "desktop" && compilation.name == "test")
    }.flatMap {
        listOfNotNull(it.compileDependencyConfigurationName, it.runtimeDependencyConfigurationName)
    }
}.toSet() + "commonMainCompileDependenciesMetadata"

val checkNoMaterial = tasks.register("checkNoMaterial") {
    val classpaths = configurations.filter {
        // Hot Reload agrega classpaths locales con compose.desktop.currentOs que no se publican.
        it.isCanBeResolved && it.name in checkedClasspaths &&
            !it.name.startsWith("desktopDev") && !it.name.startsWith("composeHotReloadDev")
    }
    check(classpaths.any { it.name == "desktopTestRuntimeClasspath" }) {
        "Falta el classpath de las pruebas de escritorio"
    }
    val materialGroups = setOf(
        "androidx.compose.material", "androidx.compose.material3",
        "org.jetbrains.compose.material", "org.jetbrains.compose.material3",
    )
    for (classpath in classpaths) {
        val classpathName = classpath.name
        inputs.property(classpathName, classpath.incoming.resolutionResult.rootComponent.map { root ->
            val visited = mutableSetOf(root.id)
            val pending = ArrayDeque(listOf(root))
            val found = mutableListOf<String>()
            while (pending.isNotEmpty()) {
                for (dependency in pending.removeFirst().dependencies) {
                    if (dependency is UnresolvedDependencyResult) {
                        error("No se pudo resolver $classpathName: ${dependency.attempted.displayName}")
                    }
                    if (dependency !is ResolvedDependencyResult) continue
                    val selected = dependency.selected
                    if (!visited.add(selected.id)) continue
                    pending.addLast(selected)
                    val id = selected.id as? ModuleComponentIdentifier ?: continue
                    if (materialGroups.any { id.group == it || id.group.startsWith("$it.") }) {
                        found += "$classpathName: ${id.displayName}"
                    }
                }
            }
            found.sorted()
        })
    }
    doLast {
        val forbidden = inputs.properties.values.flatMap { it as List<*> }
        check(forbidden.isEmpty()) { "Material en el classpath de kore-agent-ui: " + forbidden.joinToString() }
    }
}

tasks.named("check") { dependsOn(checkNoMaterial) }
