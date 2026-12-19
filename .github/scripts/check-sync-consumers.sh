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
            filter { includeGroup("com.keltam.kore") }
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
            filter { includeGroup("com.keltam.kore") }
        }
        google()
        mavenCentral()
    }
}
rootProject.name = "sync-consumer"
include(":features:notes:data", ":core:archive")
GRADLE

data=features/notes/data
archive=core/archive
mkdir -p "$data/src/main/kotlin" "$archive/src/main/kotlin"
cat > "$archive/build.gradle.kts" <<GRADLE
plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.ksp)
    id("com.keltam.kore") version "$version"
}
kotlin { jvmToolchain(17) }
kore { namedArguments = false }
GRADLE

cp "$archive/build.gradle.kts" "$data/build.gradle.kts"
cat >> "$data/build.gradle.kts" <<'GRADLE'

dependencies { implementation(project(":core:archive")) }

tasks.register<JavaExec>("checkSync") {
    classpath = sourceSets["main"].runtimeClasspath
    mainClass.set("com.ejemplo.notas.data.NotesCallsKt")
}
GRADLE

cat > "$archive/src/main/kotlin/ArchiveRepositoryImpl.kt" <<'KOTLIN'
package com.ejemplo.archivo

import com.keltam.kore.Repository
import com.keltam.kore.sync.QueueKey
import com.keltam.kore.sync.SharedQueue

object Mutations

interface ArchiveRepository {
    suspend fun delete(id: Int, operation: suspend () -> Unit)
}

@Repository
class ArchiveRepositoryImpl : ArchiveRepository {
    @SharedQueue(Mutations::class)
    override suspend fun delete(@QueueKey id: Int, operation: suspend () -> Unit) = operation()
}
KOTLIN

cat > "$data/src/main/kotlin/NotesCalls.kt" <<'KOTLIN'
package com.ejemplo.notas.data

import com.ejemplo.archivo.ArchiveRepository
import com.ejemplo.archivo.Mutations
import com.keltam.kore.Repository
import com.keltam.kore.generated.KoreModule__ccore_carchive
import com.keltam.kore.generated.KoreModule__cfeatures_cnotes_cdata
import com.keltam.kore.sync.Concurrent
import com.keltam.kore.sync.QueueKey
import com.keltam.kore.sync.SharedQueue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.koin.dsl.koinApplication

interface NotesRepository {
    suspend fun sync(operation: suspend () -> Unit)
    suspend fun refresh(operation: suspend () -> Unit)
    suspend fun save(id: Int, operation: suspend () -> Unit)
    suspend fun stream(operation: suspend () -> Unit): Flow<Int>
}

@Repository
class NotesRepositoryImpl : NotesRepository {
    override suspend fun sync(operation: suspend () -> Unit) = operation()

    @Concurrent
    override suspend fun refresh(operation: suspend () -> Unit) = operation()

    @SharedQueue(Mutations::class)
    override suspend fun save(@QueueKey id: Int, operation: suspend () -> Unit) = operation()

    override suspend fun stream(operation: suspend () -> Unit): Flow<Int> {
        operation()
        return flowOf(1)
    }
}

private typealias Call = suspend (suspend () -> Unit) -> Unit

private suspend fun checkOverlap(expected: Boolean, first: Call, second: Call) = withTimeout(5_000) {
    val release = CompletableDeferred<Unit>()
    val enteredFirst = CompletableDeferred<Unit>()
    val enteredSecond = CompletableDeferred<Unit>()
    val a = launch(start = CoroutineStart.UNDISPATCHED) {
        first {
            enteredFirst.complete(Unit)
            release.await()
        }
    }
    val b = launch(start = CoroutineStart.UNDISPATCHED) {
        second { enteredSecond.complete(Unit) }
    }
    check(enteredFirst.isCompleted)
    check(enteredSecond.isCompleted == expected)
    release.complete(Unit)
    a.join()
    b.join()
    check(enteredSecond.isCompleted)
}

fun main() = runBlocking {
    // Los dos módulos incluyen la misma instancia de koreSyncModule. Koin aplana los includes
    // en un conjunto: con allowOverride(false), registrar el single dos veces rompería el arranque.
    val application = koinApplication {
        allowOverride(false)
        modules(KoreModule__cfeatures_cnotes_cdata.module, KoreModule__ccore_carchive.module)
    }
    try {
        val first = application.koin.get<NotesRepository>()
        val second = application.koin.get<NotesRepository>()
        val archive = application.koin.get<ArchiveRepository>()
        check(first !== second)
        checkOverlap(false, first::sync, second::sync)
        checkOverlap(true, first::refresh, second::refresh)
        checkOverlap(true, { first.stream(it) }, { second.stream(it) })
        checkOverlap(true, { first.save(1, it) }, { second.save(2, it) })
        checkOverlap(false, { first.save(1, it) }, { archive.delete(1, it) })
    } finally {
        application.close()
    }
}
KOTLIN

"$repo/gradlew" -p "$project" --console=plain :features:notes:data:checkSync
