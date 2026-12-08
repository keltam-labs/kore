plugins {
    id("kore.kmp-library")
}

description = "Kore: reconocimiento de voz local con Whisper"

kotlin {
    jvmToolchain(21)
    android {
        minSdk = 26
    }

    sourceSets {
        commonMain.dependencies {
            api(project(":kore-speech"))
            implementation(libs.llamatik.core)
            implementation(libs.ktor.client.core)
            implementation(libs.okio)
        }
        androidMain.dependencies {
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
