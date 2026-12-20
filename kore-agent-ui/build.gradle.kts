import org.jetbrains.kotlin.gradle.tasks.KotlinCompilationTask

plugins {
    id("kore.kmp-library")
    alias(libs.plugins.ksp)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.compose.multiplatform)
    alias(libs.plugins.compose.compiler)
}

description = "Kore: agent chat components and ViewModel"

kotlin {
    sourceSets {
        commonMain {
            kotlin.srcDir("build/generated/ksp/metadata/commonMain/kotlin")
        }
        commonMain.dependencies {
            api(project(":kore"))
            // The UI uses Foundation. Keep the transitive Material3 dependency because
            // kore-compose needs it for BottomSheetUiSubstate.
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
    arg("kore.moduleId", "com.keltam.kore.agent.ui.AgentChatKore")
}

tasks.configureEach {
    // Compilations, other KSP tasks and published sources.jar files read KSP output from commonMain.
    val readsGenerated = this is KotlinCompilationTask<*> || name.startsWith("ksp") || name.endsWith("ourcesJar")
    if (name != "kspCommonMainKotlinMetadata" && readsGenerated) {
        dependsOn("kspCommonMainKotlinMetadata")
    }
}

// UI tests in this module run only on desktop.
disableWebComposeTestChecks()

val checkNoMaterial = tasks.register("checkNoMaterial") {
    val sources = fileTree("src") { include("**/*.kt", "**/*.java") }
    val materialImport = Regex("""(?m)^\s*import\s+(?:androidx|org\.jetbrains)\.compose\.material3?\.""")
    val materialGroup = Regex("""(?:androidx|org\.jetbrains)\.compose\.material3?(?:\..*)?""")
    val directMaterial = configurations
        .flatMap { configuration ->
            configuration.dependencies.filter { materialGroup.matches(it.group.orEmpty()) }.map {
                "${configuration.name}: ${it.group}:${it.name}"
            }
        }.distinct()
        .sorted()

    inputs.files(sources)
    inputs.property("directMaterial", directMaterial)
    doLast {
        val forbidden = sources.files.filter { materialImport.containsMatchIn(it.readText()) }.map { it.path } +
            directMaterial
        check(forbidden.isEmpty()) { "Direct use of Material in kore-agent-ui: " + forbidden.joinToString() }
    }
}

tasks.named("check") { dependsOn(checkNoMaterial) }
