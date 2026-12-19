#!/usr/bin/env bash
# Extiende el proyecto sin Web del smoke test con un tema propio.
set -euo pipefail

kore=$(cd "$(dirname "$1")" && pwd)/$(basename "$1")
cd "$2"
mkdir -p core/design/src/commonMain/kotlin/com/ejemplo/notas/design

cat > core/design/build.gradle.kts <<'GRADLE'
plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.android.kotlin.multiplatform.library)
    alias(libs.plugins.ksp)
    alias(libs.plugins.compose.multiplatform)
    alias(libs.plugins.compose.compiler)
    alias(libs.plugins.kore)
}

kotlin {
    jvmToolchain(17)
    android {
        namespace = "com.ejemplo.notas.core.design"
        compileSdk {
            version = release(libs.versions.android.compileSdk.get().toInt()) {
                minorApiLevel = libs.versions.android.compileSdkMinor.get().toInt()
            }
        }
        minSdk = libs.versions.android.minSdk.get().toInt()
    }
    if (providers.gradleProperty("kore.ios").orNull != "false") {
        iosArm64()
        iosSimulatorArm64()
    }
    jvm("desktop")
    sourceSets {
        commonMain.dependencies {
            implementation(libs.compose.runtime)
            implementation(libs.compose.material3)
        }
    }
}
GRADLE

cat > core/design/src/commonMain/kotlin/com/ejemplo/notas/design/NotasTheme.kt <<'KOTLIN'
package com.ejemplo.notas.design

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import com.keltam.kore.KoreTheme

@KoreTheme
@Composable
fun NotasTheme(content: @Composable () -> Unit) {
    MaterialTheme(content = content)
}
KOTLIN

printf '\ninclude(":core:design")\n' >> settings.gradle.kts
"$kore" new screen notes Otra
screen=features/notes/ui/src/commonMain/kotlin/com/ejemplo/notas/features/notes/ui/otra/OtraScreen.kt
grep -Fxq 'import com.ejemplo.notas.design.NotasTheme' "$screen"
grep -Fxq '    NotasTheme {' "$screen"
./gradlew koreNameArguments -Pkore.ios=false --console=plain
./gradlew build -Pkore.ios=false --console=plain
