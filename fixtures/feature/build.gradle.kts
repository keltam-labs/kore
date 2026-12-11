import org.jetbrains.kotlin.gradle.ExperimentalWasmDsl
import org.jetbrains.kotlin.gradle.tasks.KotlinCompilationTask

// Un módulo de prueba del procesador (ver fixtures/README.md): no se publica.
plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.android.kotlin.multiplatform.library)
    alias(libs.plugins.ksp)
}

// Como en el resto del repo: sin iOS solo con kore.ios=false.
val iosEnabled = providers.gradleProperty("kore.ios").orNull?.trim() != "false"

kotlin {
    jvmToolchain(17)
    // Una librería con API explícita: el código generado declara su visibilidad y lo cumple.
    explicitApi()

    android {
        namespace = "com.gucodero.kore.fixtures.feature"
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
            implementation(project(":kore-sync"))
            implementation(project(":kore-ktorfit"))
            implementation(project(":kore-networking"))
        }
    }
}

dependencies {
    // El procesador corre una sola vez, sobre commonMain. En un proyecto que usa Kore publicado:
    // add("kspCommonMainMetadata", libs.kore.compiler)
    add("kspCommonMainMetadata", project(":kore-compiler"))
    // El de Ktorfit, en la misma tarea: genera create<Interfaz>() para cada @Api, que el módulo de Koin llama.
    add("kspCommonMainMetadata", libs.ktorfit.ksp)
}

// Todo lo que lee las fuentes de commonMain espera al código generado: cada compilación de Kotlin y las tareas de KSP
// de cada target (que KSP crea aunque no tengan procesador).
tasks.configureEach {
    if (name != "kspCommonMainKotlinMetadata" && (this is KotlinCompilationTask<*> || name.startsWith("ksp"))) {
        dependsOn("kspCommonMainKotlinMetadata")
    }
}
