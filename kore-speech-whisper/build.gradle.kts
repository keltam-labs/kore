import com.android.build.api.dsl.KotlinMultiplatformAndroidLibraryExtension
import org.jetbrains.kotlin.gradle.dsl.KotlinMultiplatformExtension

plugins {
    id("kore.kmp-library") apply false
}

extra["kore.webTargets"] = false
apply(plugin = "kore.kmp-library")

description = "Kore: reconocimiento de voz local con Whisper"

configure<KotlinMultiplatformExtension> {
    jvmToolchain(21)
    (this as ExtensionAware).extensions.configure<KotlinMultiplatformAndroidLibraryExtension>("android") {
        minSdk = 26
    }

    sourceSets {
        getByName("commonMain").dependencies {
            api(project(":kore-speech"))
            implementation(libs.llamatik.core)
            implementation(libs.ktor.client.core)
            implementation(libs.okio)
        }
        getByName("androidMain").dependencies {
            api(libs.androidx.activity)
            implementation(libs.ktor.client.okhttp)
        }
        // iosMain lo crea la jerarquía por defecto después: findByName aún no lo encontraría.
        matching { it.name == "iosMain" }.configureEach {
            dependencies {
                implementation(libs.ktor.client.darwin)
            }
        }
        getByName("desktopMain").dependencies {
            implementation(libs.ktor.client.okhttp)
        }
        getByName("desktopTest").dependencies {
            implementation(libs.ktor.client.mock)
        }
    }
}
