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
rootProject.name = "networking-consumer"
include(":features:notes:data", ":apps:main")
GRADLE

for module in features/notes/data apps/main; do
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

cat >> features/notes/data/build.gradle.kts <<'GRADLE'
kore {
    networking()
}
GRADLE

cat >> apps/main/build.gradle.kts <<GRADLE
kore {
    app()
    testing()
    packageName.set("com.ejemplo.notas")
}
dependencies {
    implementation(project(":features:notes:data"))
    testImplementation("com.gucodero.kore:kore-networking:$version")
    testImplementation(libs.kotlin.test.junit)
}
GRADLE
cat > features/notes/data/src/main/kotlin/NotesRemote.kt <<'KOTLIN'
package com.ejemplo.notas.data

import com.gucodero.kore.networking.HttpClientInstance
import com.gucodero.kore.networking.NetworkOutput
import com.gucodero.kore.networking.requireSuccess
import com.gucodero.kore.networking.safeApiCall
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.get

const val STATUS = "status"

@HttpClientInstance
fun notesClient(clients: Clients): HttpClient = clients.notes

@HttpClientInstance(STATUS)
fun statusClient(clients: Clients): HttpClient = clients.status

class Clients(val notes: HttpClient, val status: HttpClient)

suspend fun numbers(client: HttpClient): NetworkOutput<List<Int>> =
    safeApiCall { client.get("https://example.test/numbers").requireSuccess().body<List<Int>>() }
KOTLIN

mkdir -p apps/main/src/test/kotlin
cat > apps/main/src/test/kotlin/NetworkingConsumerTest.kt <<'KOTLIN'
package com.ejemplo.notas

import com.ejemplo.notas.data.Clients
import com.ejemplo.notas.data.STATUS
import com.ejemplo.notas.data.numbers
import com.gucodero.kore.output.Output
import com.gucodero.kore.test.fakeHttpClient
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import org.koin.core.qualifier.named
import org.koin.dsl.koinApplication
import org.koin.dsl.module
import kotlin.test.Test
import kotlin.test.assertEquals

class NetworkingConsumerTest {
    @Test
    fun givenPublishedModules_whenAppLoadsClients_thenManualCallsUseBoth() = runTest {
        val headers = headersOf(HttpHeaders.ContentType, "application/json")
        fakeHttpClient(expectSuccess = false) { respond("[1]", headers = headers) }.use { notes ->
            fakeHttpClient { respond("[2]", headers = headers) }.use { status ->
                val application = koinApplication {
                    allowOverride(false)
                    modules(koreModules + module { single { Clients(notes, status) } })
                }
                try {
                    assertEquals(Output.Success(listOf(1)), numbers(application.koin.get<HttpClient>()))
                    assertEquals(Output.Success(listOf(2)), numbers(application.koin.get<HttpClient>(named(STATUS))))
                } finally {
                    application.close()
                }
            }
        }
    }
}
KOTLIN

"$repo/gradlew" -p "$project" --console=plain :apps:main:test
