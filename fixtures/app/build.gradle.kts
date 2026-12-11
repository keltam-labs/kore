import org.jetbrains.kotlin.gradle.ExperimentalWasmDsl
import org.jetbrains.kotlin.gradle.tasks.KotlinCompilationTask

// Un módulo de prueba del procesador (ver fixtures/README.md): no se publica.
plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.android.kotlin.multiplatform.library)
    alias(libs.plugins.ksp)
    alias(libs.plugins.compose.multiplatform)
    alias(libs.plugins.compose.compiler)
}

// Como en el resto del repo: sin iOS solo con kore.ios=false.
val iosEnabled = providers.gradleProperty("kore.ios").orNull?.trim() != "false"

kotlin {
    jvmToolchain(17)

    android {
        namespace = "com.gucodero.kore.fixtures.app"
        compileSdk {
            version = release(libs.versions.android.compileSdk.get().toInt()) {
                minorApiLevel = libs.versions.android.compileSdkMinor.get().toInt()
            }
        }
        minSdk = libs.versions.android.minSdk.get().toInt()
        withHostTest {}
    }
    if (iosEnabled) {
        iosArm64()
        iosSimulatorArm64()
    }
    jvm("desktop")
    js {
        browser()
    }
    @OptIn(ExperimentalWasmDsl::class)
    wasmJs {
        browser()
    }

    sourceSets {
        // El código que genera Kore para commonMain: lo ven todos los targets.
        commonMain {
            kotlin.srcDir("build/generated/ksp/metadata/commonMain/kotlin")
        }
        commonMain.dependencies {
            implementation(project(":kore"))
            implementation(project(":fixtures:feature"))
            implementation(project(":kore-ktorfit"))
            implementation(project(":kore-networking"))
            implementation(project(":kore-compose"))
            implementation(libs.compose.material3)
        }
        commonTest.dependencies {
            implementation(libs.kotlin.test)
            implementation(project(":kore-test"))
            implementation(libs.ktor.client.mock)
        }
    }
}

dependencies {
    // El procesador corre una sola vez, sobre commonMain. En un proyecto que usa Kore publicado:
    // add("kspCommonMainMetadata", libs.kore.compiler)
    add("kspCommonMainMetadata", project(":kore-compiler"))
}

// Todo lo que lee las fuentes de commonMain espera al código generado: cada compilación de Kotlin y las tareas de KSP
// de cada target (que KSP crea aunque no tengan procesador).
tasks.configureEach {
    if (name != "kspCommonMainKotlinMetadata" && (this is KotlinCompilationTask<*> || name.startsWith("ksp"))) {
        dependsOn("kspCommonMainKotlinMetadata")
    }
}

// El plugin de Compose exige un binario ejecutable en js y wasmJs para correr ahí tests de UI. Este módulo no los
// tiene (los tests que dibujan Compose corren solo en escritorio), así que el chequeo no aplica.
tasks.matching { it.name.startsWith("checkComposeUiTestConfiguration") }.configureEach { enabled = false }
