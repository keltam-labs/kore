#!/usr/bin/env bash
set -euo pipefail

repo=$(cd "$(dirname "$0")/../.." && pwd)
version=$(sed -n 's/^kore\.version=//p' "$repo/gradle.properties")
: "${version:?Falta kore.version en gradle.properties}"
agp=$(sed -n 's/^agp = "\(.*\)"$/\1/p' "$repo/gradle/libs.versions.toml")
: "${agp:?Falta agp en gradle/libs.versions.toml}"
foojay=$(sed -n 's/^[[:space:]]*id("org\.gradle\.toolchains\.foojay-resolver-convention") version "\([^"]*\)".*$/\1/p' "$repo/settings.gradle.kts")
: "${foojay:?Falta la versión de foojay en settings.gradle.kts}"
project=$(mktemp -d)
trap 'rm -rf "$project"' EXIT
cd "$project"

mkdir gradle
cp "$repo/gradle/libs.versions.toml" gradle/
cat > gradle.properties <<'PROPERTIES'
android.useAndroidX=true
# Empaquetar las bibliotecas nativas de Whisper en el APK no cabe en el heap por defecto de Gradle.
org.gradle.jvmargs=-Xmx3g -Dfile.encoding=UTF-8
org.gradle.java.installations.fromEnv=JAVA_HOME_17_X64,JAVA_HOME_21_X64,JAVA_HOME_17_arm64,JAVA_HOME_21_arm64,JAVA_HOME_17_ARM64,JAVA_HOME_21_ARM64
PROPERTIES

cat > build.gradle.kts <<GRADLE
plugins {
    alias(libs.plugins.kotlin.jvm) apply false
    id("com.android.application") version "$agp" apply false
}
GRADLE

cat > settings.gradle.kts <<GRADLE
pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

plugins {
    id("org.gradle.toolchains.foojay-resolver-convention") version "$foojay"
}

dependencyResolutionManagement {
    repositories {
        exclusiveContent {
            forRepository { mavenLocal() }
            filter { includeGroup("com.gucodero.kore") }
        }
        google()
        mavenCentral()
    }
}

rootProject.name = "speech-consumers"
include(":android-base", ":android-whisper", ":jvm-base", ":jvm-whisper")
GRADLE

android_consumer() {
    local module=$1 min_sdk=$2 artifact=$3 source=$4
    mkdir -p "$module/src/main/kotlin"
    echo '<manifest />' > "$module/src/main/AndroidManifest.xml"
    printf '%s\n' "$source" > "$module/src/main/kotlin/Consumer.kt"
    cat > "$module/build.gradle.kts" <<GRADLE
plugins {
    id("com.android.application")
}

android {
    namespace = "com.ejemplo.speech"
    compileSdk {
        version = release(libs.versions.android.compileSdk.get().toInt()) {
            minorApiLevel = libs.versions.android.compileSdkMinor.get().toInt()
        }
    }
    defaultConfig {
        minSdk = $min_sdk
        targetSdk = libs.versions.android.compileSdk.get().toInt()
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
dependencies {
    implementation("com.gucodero.kore:$artifact:$version")
}
GRADLE
}

jvm_consumer() {
    local module=$1 java_version=$2 artifact=$3 source=$4
    mkdir -p "$module/src/main/kotlin"
    printf '%s\n' "$source" > "$module/src/main/kotlin/Main.kt"
    cat > "$module/build.gradle.kts" <<GRADLE
plugins {
    alias(libs.plugins.kotlin.jvm)
    application
}

kotlin { jvmToolchain($java_version) }
application { mainClass.set("MainKt") }

dependencies {
    implementation("com.gucodero.kore:$artifact:$version")
}
GRADLE
}

android_consumer android-base 24 kore-speech '
import com.gucodero.kore.speech.KoreSpeech

fun recognizer() = KoreSpeech.recognizer()'
android_consumer android-whisper 26 kore-speech-whisper '
import android.content.Context
import com.gucodero.kore.speech.whisper.KoreSpeechWhisper

fun recognizer(context: Context) = KoreSpeechWhisper.recognizer(context)'
jvm_consumer jvm-base 17 kore-speech '
import com.gucodero.kore.speech.KoreSpeech
import com.gucodero.kore.speech.SpeechAvailability
import com.gucodero.kore.speech.SpeechUnavailableReason

fun main() {
    check(Runtime.version().feature() == 17)
    check(KoreSpeech.recognizer().availability ==
        SpeechAvailability.Unavailable(SpeechUnavailableReason.BackendNotConfigured))
    check(runCatching {
        Class.forName("com.gucodero.kore.speech.whisper.KoreSpeechWhisper")
    }.exceptionOrNull() is ClassNotFoundException)
}'
jvm_consumer jvm-whisper 21 kore-speech-whisper '
import com.gucodero.kore.speech.whisper.KoreSpeechWhisper

fun recognizer() = KoreSpeechWhisper.recognizer()'

"$repo/gradlew" -p "$project" --console=plain \
    :android-base:assembleDebug :android-whisper:assembleDebug \
    :jvm-base:run :jvm-whisper:classes

base_manifest=$(find android-base/build/intermediates/merged_manifest -name AndroidManifest.xml -print -quit)
test -s "$base_manifest"
if grep -Fq 'android.permission.RECORD_AUDIO' "$base_manifest"; then
    echo "::error::El consumidor Android base declara RECORD_AUDIO en su manifest combinado"
    exit 1
fi
