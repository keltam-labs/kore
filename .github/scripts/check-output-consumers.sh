#!/usr/bin/env bash
set -euo pipefail

# For local runs, first run ./gradlew publishToMavenLocal -Pkore.ios=false.
repo=$(cd "$(dirname "$0")/../.." && pwd)
version=$(sed -n 's/^kore\.version=//p' "$repo/gradle.properties")
: "${version:?Missing kore.version in gradle.properties}"
foojay=$(sed -n 's/^[[:space:]]*id("org\.gradle\.toolchains\.foojay-resolver-convention") version "\([^"]*\)".*$/\1/p' "$repo/settings.gradle.kts")
: "${foojay:?Missing foojay version in settings.gradle.kts}"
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
rootProject.name = "output-consumer"
include(":coreOnly", ":features:notes:domain", ":features:notes:data", ":features:notes:ui", ":features:notes:fixture", ":apps:main")
GRADLE

# Declare plugins at the root so all modules share a classloader, including those without Kore.
cat > build.gradle.kts <<GRADLE
plugins {
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.ksp) apply false
    id("com.keltam.kore") version "$version" apply false
}
GRADLE

for module in features/notes/{domain,data,ui} apps/main coreOnly; do
    mkdir -p "$module/src/main/kotlin"
    cat > "$module/build.gradle.kts" <<GRADLE
plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.ksp)
    id("com.keltam.kore")
}
kotlin { jvmToolchain(17) }
GRADLE
done

# As in the CLI template, the fixture module omits the Kore plugin.
mkdir -p features/notes/fixture/src/main/kotlin
cat > features/notes/fixture/build.gradle.kts <<GRADLE
plugins {
    alias(libs.plugins.kotlin.jvm)
}
kotlin { jvmToolchain(17) }
dependencies {
    implementation("com.keltam.kore:kore-output:$version")
}
GRADLE

for layer in data ui fixture; do
    cat >> "features/notes/$layer/build.gradle.kts" <<'GRADLE'
dependencies {
    implementation(project(":features:notes:domain"))
}
GRADLE
done

cat >> apps/main/build.gradle.kts <<'GRADLE'
kore {
    app()
    packageName.set("com.example.notes")
}
dependencies {
    implementation(project(":features:notes:data"))
    implementation(project(":features:notes:ui"))
}
GRADLE

cat > features/notes/domain/src/main/kotlin/NotesRepository.kt <<'KOTLIN'
package com.example.notes.domain

import com.keltam.kore.output.Output

sealed interface NotesError {
    data object NoNotes : NotesError
}

interface NotesRepository {
    suspend fun firstNote(): Output<String, NotesError>
}
KOTLIN

cat > features/notes/fixture/src/main/kotlin/NotesFixture.kt <<'KOTLIN'
package com.example.notes.fixture

import com.example.notes.domain.NotesError
import com.keltam.kore.output.Output

fun buildNote(text: String = "Test note"): Output<String, NotesError> = Output.Success(data = text)
KOTLIN

cat > features/notes/data/src/main/kotlin/NotesRepositoryImpl.kt <<'KOTLIN'
package com.example.notes.data

import com.example.notes.domain.NotesError
import com.example.notes.domain.NotesRepository
import com.keltam.kore.Repository
import com.keltam.kore.output.Output

@Repository
class NotesRepositoryImpl : NotesRepository {
    override suspend fun firstNote(): Output<String, NotesError> = Output.Success(data = "First note")
}
KOTLIN

cat > features/notes/ui/src/main/kotlin/NotesPresentation.kt <<'KOTLIN'
package com.example.notes.ui

import com.example.notes.domain.NotesError
import com.example.notes.domain.NotesRepository
import com.keltam.kore.output.fold
import com.keltam.kore.output.onFailure

suspend fun noteText(repository: NotesRepository, report: (NotesError) -> Unit): String {
    val output = repository.firstNote()
        .onFailure { report(it) }
        .onFailure(type = NotesError.NoNotes::class) { println(message = "No notes yet") }
    return output.fold(onSuccess = { it }, onFailure = { "No notes" })
}
KOTLIN

# El procesador usa la visibilidad de Json en el módulo consumidor para habilitar el decoder.
cat >> coreOnly/build.gradle.kts <<'GRADLE'
dependencies {
    val serialization = libs.kotlinx.serialization.json.get().versionConstraint.requiredVersion
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-core:$serialization")
}
GRADLE
cat > coreOnly/src/main/kotlin/CoreViewModel.kt <<'KOTLIN'
package com.example.coreonly

import androidx.lifecycle.SavedStateHandle
import com.keltam.kore.Action
import com.keltam.kore.KoreModel
import com.keltam.kore.KoreViewModel
import com.keltam.kore.UiEffect
import com.keltam.kore.UiIntent
import com.keltam.kore.UiState
import kotlinx.serialization.Serializable

@Serializable
sealed interface Intent : UiIntent {
    @Serializable
    data class Save(val title: String) : Intent
}

data class State(val title: String = "") : UiState

@KoreModel
class CoreViewModel(handle: SavedStateHandle) : KoreViewModel<State, Intent, UiEffect>(
    savedStateHandle = handle,
    defaultUiState = { State() },
) {
    @Action(Intent.Save::class)
    fun save(intent: Intent.Save) {
        setUiState { copy(title = intent.title) }
    }
}
KOTLIN

# Include Positional.kt in the first build. If created between builds, the Gradle file watcher
# on macOS may leave compileKotlin UP-TO-DATE without reading the file.
# The E3 checker published to Maven Local must reject a positional call.
source=features/notes/domain/src/main/kotlin/Positional.kt
cat > "$source" <<'KOTLIN'
package com.example.notes.domain

annotation class Composable

@Composable
fun NotesTitle(first: Int, second: Int) {
    println(message = first + second)
}

fun label(value: Int) = value.toString()
val title = label(42)
val pair = Pair(first = 1, second = 2)
KOTLIN
if "$repo/gradlew" -p "$project" --console=plain :features:notes:domain:compileKotlin > e3.log 2>&1; then
    echo "E3 accepted label(42)" >&2
    exit 1
fi
grep -F '[Kore] E3: name the argument: `value = …`' e3.log || { cat e3.log; exit 1; }
"$repo/gradlew" -p "$project" --console=plain :features:notes:domain:koreNameArguments
grep -F 'label(value = 42)' "$source"
"$repo/gradlew" -p "$project" --console=plain :features:notes:domain:spotlessApply
grep -Fx '    second = 2,' "$source"
grep -Fx '    first: Int,' "$source"
grep -Fx '    second: Int,' "$source"
"$repo/gradlew" -p "$project" --console=plain :features:notes:fixture:compileKotlin :apps:main:compileKotlin

"$repo/gradlew" -p "$project" --console=plain --no-build-cache -Pkore.mcp=false :coreOnly:compileKotlin 2>&1 | tee core-only.log
grep -F 'Missing kotlinx-serialization-json in the module of com.example.coreonly.Intent' core-only.log
generated=coreOnly/build/generated/ksp
find "$generated" -name CoreViewModelDispatch.kt | grep -q .
if grep -RE 'KoreIntentDecoder|decodeCoreViewModelIntent' "$generated"; then
    echo "Unexpected intent decoder with serialization-core alone" >&2
    exit 1
fi
