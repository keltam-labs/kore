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
            // La UI propia usa Foundation. Se conserva Material3 transitivo porque
            // kore-compose lo necesita para BottomSheetUiSubstate.
            api(project(":kore-agent"))
            api(project(":kore-speech"))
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

val checkNoMaterial = tasks.register("checkNoMaterial") {
    val sources = fileTree("src") { include("**/*.kt", "**/*.java") }
    val materialImport = Regex("""(?m)^\s*import\s+(?:androidx|org\.jetbrains)\.compose\.material3?\.""")
    val materialGroup = Regex("""(?:androidx|org\.jetbrains)\.compose\.material3?(?:\..*)?""")
    val directMaterial = configurations.flatMap { configuration ->
        configuration.dependencies.filter { materialGroup.matches(it.group.orEmpty()) }.map {
            "${configuration.name}: ${it.group}:${it.name}"
        }
    }.distinct().sorted()

    inputs.files(sources)
    inputs.property("directMaterial", directMaterial)
    doLast {
        val forbidden = sources.files.filter { materialImport.containsMatchIn(it.readText()) }.map { it.path } +
            directMaterial
        check(forbidden.isEmpty()) { "Uso directo de Material en kore-agent-ui: " + forbidden.joinToString() }
    }
}

tasks.named("check") { dependsOn(checkNoMaterial) }
