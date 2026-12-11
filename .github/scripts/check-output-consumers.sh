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
rootProject.name = "output-consumer"
include(":features:notes:domain", ":features:notes:data", ":features:notes:ui", ":apps:main")
GRADLE

for module in features/notes/{domain,data,ui} apps/main; do
    mkdir -p "$module/src/main/kotlin"
    cat > "$module/build.gradle.kts" <<GRADLE
plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.ksp)
    id("com.gucodero.kore") version "$version"
}
kotlin { jvmToolchain(17) }
GRADLE
done

for layer in data ui; do
    cat >> "features/notes/$layer/build.gradle.kts" <<'GRADLE'
dependencies {
    implementation(project(":features:notes:domain"))
}
GRADLE
done

cat >> apps/main/build.gradle.kts <<'GRADLE'
kore {
    app()
    packageName.set("com.ejemplo.notas")
}
dependencies {
    implementation(project(":features:notes:data"))
    implementation(project(":features:notes:ui"))
}
GRADLE

cat > features/notes/domain/src/main/kotlin/NotesRepository.kt <<'KOTLIN'
package com.ejemplo.notas.domain

import com.gucodero.kore.output.Output

sealed interface NotesError {
    data object SinNotas : NotesError
}

interface NotesRepository {
    suspend fun firstNote(): Output<String, NotesError>
}
KOTLIN

cat > features/notes/data/src/main/kotlin/NotesRepositoryImpl.kt <<'KOTLIN'
package com.ejemplo.notas.data

import com.ejemplo.notas.domain.NotesError
import com.ejemplo.notas.domain.NotesRepository
import com.gucodero.kore.Repository
import com.gucodero.kore.output.Output

@Repository
class NotesRepositoryImpl : NotesRepository {
    override suspend fun firstNote(): Output<String, NotesError> = Output.Success("Primera nota")
}
KOTLIN

cat > features/notes/ui/src/main/kotlin/NotesPresentation.kt <<'KOTLIN'
package com.ejemplo.notas.ui

import com.ejemplo.notas.domain.NotesError
import com.ejemplo.notas.domain.NotesRepository
import com.gucodero.kore.output.fold
import com.gucodero.kore.output.onFailure

suspend fun noteText(repository: NotesRepository, report: (NotesError) -> Unit): String {
    val output = repository.firstNote()
        .onFailure { report(it) }
        .onFailure(NotesError.SinNotas::class) { println("Todavía no hay notas") }
    return output.fold(onSuccess = { it }, onFailure = { "No hay notas" })
}
KOTLIN

"$repo/gradlew" -p "$project" --console=plain :apps:main:compileKotlin
