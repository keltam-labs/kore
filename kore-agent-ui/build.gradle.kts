import org.jetbrains.kotlin.gradle.tasks.KotlinCompilationTask

plugins {
    id("kore.kmp-library")
    alias(libs.plugins.ksp)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.compose.multiplatform)
    alias(libs.plugins.compose.compiler)
}

description = "Kore: estado y ViewModel del chat del agente"

kotlin {
    sourceSets {
        commonMain {
            kotlin.srcDir("build/generated/ksp/metadata/commonMain/kotlin")
        }
        commonMain.dependencies {
            api(project(":kore"))
            api(project(":kore-agent"))
            implementation(project(":kore-compose"))
        }
        commonTest.dependencies {
            implementation(project(":kore-test"))
        }
        val desktopTest by getting {
            dependencies {
                implementation(compose.desktop.currentOs)
                implementation(libs.compose.foundation)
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
