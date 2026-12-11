#!/usr/bin/env bash
set -euo pipefail

# Publica antes en Maven local con ./gradlew publishToMavenLocal -Pkore.ios=false.
# --kmp prueba también Android Host, Desktop, JS y Wasm. --kmp-ios añade iOS y requiere la publicación con kore.ios=true.
case "${1:-}" in
    "") multiplatform=false; ios=false ;;
    --kmp) multiplatform=true; ios=false ;;
    --kmp-ios) multiplatform=true; ios=true ;;
    *) printf 'Uso: %s [--kmp | --kmp-ios]\n' "$0" >&2; exit 2 ;;
esac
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
rootProject.name = "networking-consumer"
include(":features:notes:data", ":apps:main")
GRADLE

# KSP y el plugin de Kore agotan la Metaspace por defecto (384 MiB): se usan los jvmargs del repo.
grep -E '^(org\.gradle\.jvmargs|kotlin\.daemon\.jvmargs)=' "$repo/gradle.properties" > gradle.properties

if "$multiplatform"; then
    kotlin_plugin='alias(libs.plugins.kotlin.multiplatform)'
    android_plugin='alias(libs.plugins.android.kotlin.multiplatform.library)'
    main_set=commonMain
    test_set=commonTest
    main_scope=commonMainImplementation
    test_scope=commonTestImplementation
    test_library=libs.kotlin.test
    printf 'android.useAndroidX=true\n' >> gradle.properties
    mkdir -p apps/main/karma.config.d
    cp "$repo/fixtures/app/karma.config.d/import-meta.js" apps/main/karma.config.d/
    # app() agrega kore-compose: el módulo de la app necesita el plugin de Compose para empaquetar skiko en js y
    # wasmJs. Los plugins se declaran en la raíz para que los módulos compartan su classloader.
    cat > build.gradle.kts <<'GRADLE'
plugins {
    alias(libs.plugins.kotlin.multiplatform) apply false
    alias(libs.plugins.android.kotlin.multiplatform.library) apply false
    alias(libs.plugins.compose.multiplatform) apply false
    alias(libs.plugins.compose.compiler) apply false
    alias(libs.plugins.kotlin.serialization) apply false
    alias(libs.plugins.ksp) apply false
}
GRADLE
else
    kotlin_plugin='alias(libs.plugins.kotlin.jvm)'
    android_plugin=
    main_set=main
    test_set=test
    main_scope=implementation
    test_scope=testImplementation
    test_library=libs.kotlin.test.junit
fi

for module in features/notes/data apps/main; do
    mkdir -p "$module/src/$main_set/kotlin"
    compose_plugins=
    if "$multiplatform" && [[ "$module" == apps/main ]]; then
        compose_plugins=$'alias(libs.plugins.compose.multiplatform)\n    alias(libs.plugins.compose.compiler)'
    fi
    cat > "$module/build.gradle.kts" <<GRADLE
plugins {
    $kotlin_plugin
    $android_plugin
    $compose_plugins
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
    id("com.gucodero.kore") version "$version"
}
kotlin { jvmToolchain(17) }
GRADLE
    if "$multiplatform"; then
        namespace="com.ejemplo.notas.${module##*/}"
        cat >> "$module/build.gradle.kts" <<GRADLE
kotlin {
    android {
        namespace = "$namespace"
        compileSdk {
            version = release(libs.versions.android.compileSdk.get().toInt()) {
                minorApiLevel = libs.versions.android.compileSdkMinor.get().toInt()
            }
        }
        minSdk = libs.versions.android.minSdk.get().toInt()
        withHostTest {}
    }
    jvm("desktop")
    js { browser() }
    @OptIn(org.jetbrains.kotlin.gradle.ExperimentalWasmDsl::class)
    wasmJs { browser() }
    if ($ios) {
        iosArm64()
        iosSimulatorArm64()
    }
}
GRADLE
        if [[ "$module" == apps/main ]]; then
            cat >> "$module/build.gradle.kts" <<'GRADLE'
// Sin binario ejecutable en js y wasmJs no hay tests de UI que configurar ahí.
tasks.matching { it.name.startsWith("checkComposeUiTestConfiguration") }.configureEach { enabled = false }
GRADLE
        fi
    fi
done

cat >> features/notes/data/build.gradle.kts <<'GRADLE'
kore {
    networking()
}
GRADLE

cat >> apps/main/build.gradle.kts <<GRADLE
kore {
    app()
    networking()
    testing()
    packageName.set("com.ejemplo.notas")
}
dependencies {
    add("$main_scope", project(":features:notes:data"))
    add("$test_scope", $test_library)
}
GRADLE
cat > "features/notes/data/src/$main_set/kotlin/NotesRemote.kt" <<'KOTLIN'
package com.ejemplo.notas.data

import com.gucodero.kore.RemoteDS
import com.gucodero.kore.networking.Body
import com.gucodero.kore.networking.Get
import com.gucodero.kore.networking.HttpClientInstance
import com.gucodero.kore.networking.NetworkOutput
import com.gucodero.kore.networking.Path
import com.gucodero.kore.networking.Post
import com.gucodero.kore.networking.Query
import com.gucodero.kore.networking.Url
import com.gucodero.kore.networking.requireSuccess
import com.gucodero.kore.networking.safeApiCall
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.plugins.defaultRequest
import io.ktor.client.request.get

const val STATUS = "status"

@HttpClientInstance
fun notesClient(clients: Clients): HttpClient = clients.notes

@HttpClientInstance(STATUS)
fun statusClient(clients: Clients): HttpClient = clients.status.config {
    defaultRequest { url("https://example.test/api/") }
}

class Clients(val notes: HttpClient, val status: HttpClient)

@RemoteDS(client = STATUS)
interface NotesRemoteDS {
    @Get("notes/{id}")
    suspend fun read(@Path id: String, @Query tag: String?): NetworkOutput<Note>

    @Post("notes")
    suspend fun write(@Body draft: Draft): NetworkOutput<Note>
}

@RemoteDS
interface NumbersRemoteDS {
    @Get
    suspend fun numbers(@Url endpoint: String): NetworkOutput<List<Int>>
}

data class Note(val text: String)
data class Draft(val text: String)
suspend fun numbers(client: HttpClient): NetworkOutput<List<Int>> =
    safeApiCall { client.get("https://example.test/numbers").requireSuccess().body<List<Int>>() }
KOTLIN

mapper_file="features/notes/data/src/$main_set/kotlin/NoteMappers.kt"
cat > "$mapper_file" <<'KOTLIN'
package com.ejemplo.notas.data

import com.gucodero.kore.networking.DtoMapper
import kotlinx.serialization.Serializable

@Serializable data class NoteDto(val text: String)
@Serializable data class DraftDto(val text: String)

@DtoMapper fun NoteDto.toNote(): Note = Note(text.uppercase())
@DtoMapper fun Draft.toDraftDto(): DraftDto = DraftDto(text.trim())
KOTLIN

mkdir -p "apps/main/src/$test_set/kotlin"
cat > "apps/main/src/$test_set/kotlin/NetworkingConsumerTest.kt" <<'KOTLIN'
package com.ejemplo.notas

import com.ejemplo.notas.data.Clients
import com.ejemplo.notas.data.Draft
import com.ejemplo.notas.data.Note
import com.ejemplo.notas.data.NotesRemoteDS
import com.ejemplo.notas.data.NumbersRemoteDS
import com.ejemplo.notas.data.STATUS
import com.ejemplo.notas.data.numbers
import com.gucodero.kore.output.Output
import com.gucodero.kore.test.fakeHttpClient
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.encodedPath
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import org.koin.core.qualifier.named
import org.koin.dsl.koinApplication
import org.koin.dsl.module
import kotlin.test.Test
import kotlin.test.assertEquals

class NetworkingConsumerTest {
    @Test
    fun givenPublishedModules_whenAppLoadsClients_thenManualAndGeneratedCallsUseThem() = runTest {
        val headers = headersOf(HttpHeaders.ContentType, "application/json")
        val notes = fakeHttpClient(expectSuccess = false) { request ->
            assertEquals(HttpMethod.Get, request.method)
            assertEquals("/numbers", request.url.encodedPath)
            respond("[1]", headers = headers)
        }
        val status = fakeHttpClient { request ->
            when (request.method to request.url.encodedPath) {
                HttpMethod.Get to "/numbers" -> respond("[2]", headers = headers)
                HttpMethod.Get to "/api/notes/a%2Fb" -> {
                    assertEquals("two words", request.url.parameters["tag"])
                    respond("{\"text\":\"read\"}", headers = headers)
                }
                HttpMethod.Post to "/api/notes" -> {
                    assertEquals("{\"text\":\"draft\"}", request.body.toByteArray().decodeToString())
                    respond("{\"text\":\"written\"}", headers = headers)
                }
                else -> error("Petición inesperada: ${request.method} ${request.url}")
            }
        }
        val application = koinApplication {
            allowOverride(false)
            modules(koreModules + module { single { Clients(notes, status) } })
        }
        try {
            assertEquals(Output.Success(listOf(1)), numbers(application.koin.get<HttpClient>()))
            assertEquals(Output.Success(listOf(2)), numbers(application.koin.get<HttpClient>(named(STATUS))))
            val defaultRemote = application.koin.get<NumbersRemoteDS>()
            assertEquals(Output.Success(listOf(1)), defaultRemote.numbers("https://example.test/numbers"))
            val remote = application.koin.get<NotesRemoteDS>()
            assertEquals(Output.Success(Note("READ")), remote.read("a/b", "two words"))
            assertEquals(Output.Success(Note("WRITTEN")), remote.write(Draft(" draft ")))
        } finally {
            application.close()
            notes.close()
            status.close()
        }
    }
}
KOTLIN

tasks=(:apps:main:test)
if "$multiplatform"; then
    tasks=(:apps:main:testAndroidHostTest :apps:main:desktopTest :apps:main:jsBrowserTest :apps:main:wasmJsBrowserTest)
fi
if "$ios"; then
    tasks+=(:apps:main:compileKotlinIosArm64 :apps:main:iosSimulatorArm64Test)
fi
"$repo/gradlew" -p "$project" --console=plain "${tasks[@]}"

if ! "$multiplatform"; then
    # Cambia solo el archivo de los mappers y reutiliza las salidas de KSP.
    sed 's/NoteDto/NoteDtoActualizado/g' "$mapper_file" > "$mapper_file.tmp"
    mv "$mapper_file.tmp" "$mapper_file"
    "$repo/gradlew" -p "$project" --console=plain :apps:main:test
    generated=features/notes/data/build/generated/ksp/main/kotlin/com/ejemplo/notas/data/NotesRemoteDSImpl.kt
    if ! grep -Fq '.body<NoteDtoActualizado>()' "$generated"; then
        echo 'KSP no regeneró NotesRemoteDSImpl con el tipo actualizado del mapper' >&2
        exit 1
    fi
fi
