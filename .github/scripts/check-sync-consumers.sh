#!/usr/bin/env bash
set -euo pipefail

# En local, ejecuta antes ./gradlew publishToMavenLocal -Pkore.ios=false.
repo=$(cd "$(dirname "$0")/../.." && pwd)
version=$(sed -n 's/^kore\.version=//p' "$repo/gradle.properties")
: "${version:?Falta kore.version en gradle.properties}"
foojay=$(sed -n 's/^[[:space:]]*id("org\.gradle\.toolchains\.foojay-resolver-convention") version "\([^"]*\)".*$/\1/p' "$repo/settings.gradle.kts")
: "${foojay:?Falta la versión de foojay en settings.gradle.kts}"
project=$(mktemp -d)
trap 'rm -rf "$project"' EXIT

mkdir "$project/gradle"
cp "$repo/gradle/libs.versions.toml" "$project/gradle/"
cd "$project"
cat > settings.gradle.kts <<GRADLE
pluginManagement {
    repositories {
        exclusiveContent {
            forRepository { mavenLocal() }
            filter { includeGroup("com.gucodero.kore") }
        }
        gradlePluginPortal()
        google()
        mavenCentral()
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
rootProject.name = "sync-consumer"
include(":features:notes:data")
GRADLE

data=features/notes/data
mkdir -p "$data/src/main/kotlin"
cat > "$data/build.gradle.kts" <<GRADLE
plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.ksp)
    id("com.gucodero.kore") version "$version"
}
kotlin { jvmToolchain(17) }

tasks.register<JavaExec>("checkSync") {
    classpath = sourceSets["main"].runtimeClasspath
    mainClass.set("com.ejemplo.notas.data.NotesCallsKt")
}
GRADLE

cat > "$data/src/main/kotlin/NotesCalls.kt" <<'KOTLIN'
package com.ejemplo.notas.data

import com.gucodero.kore.KoreInternalApi
import com.gucodero.kore.sync.CallQueues
import com.gucodero.kore.sync.koreSyncModule
import org.koin.dsl.koinApplication

@OptIn(KoreInternalApi::class)
internal suspend fun noteTitle(queues: CallQueues, id: Int): String =
    queues.run(listOf("nota", id)) { "Nota $id" }

@OptIn(KoreInternalApi::class)
fun main() {
    val application = koinApplication { modules(koreSyncModule) }
    try {
        val koin = application.koin
        check(koin.get<CallQueues>() === koin.get<CallQueues>())
    } finally {
        application.close()
    }
}
KOTLIN

"$repo/gradlew" -p "$project" --console=plain :features:notes:data:checkSync
