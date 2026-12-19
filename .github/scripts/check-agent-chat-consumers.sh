#!/usr/bin/env bash
set -euo pipefail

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
rootProject.name = "agent-chat-consumers"
include(":automatico", ":manual")
GRADLE

for mode in automatico manual; do
    exclusion=
    if [[ "$mode" == manual ]]; then
        exclusion='    exclude("com.keltam.kore.agent.ui.AgentChatKore")'
    fi
    mkdir "$mode"
    cp -R "$repo/fixtures/agent-chat-consumer/src" "$mode/"
    cat > "$mode/build.gradle.kts" <<GRADLE
plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.compose.multiplatform)
    alias(libs.plugins.compose.compiler)
    alias(libs.plugins.ksp)
    id("com.keltam.kore") version "$version"
    application
}
kore {
    namedArguments = false
    app()
    packageName.set("com.ejemplo.chat")
$exclusion
}
kotlin { jvmToolchain(17) }
dependencies {
    implementation("com.keltam.kore:kore-agent-ui:$version")
    implementation(libs.compose.foundation)
    testImplementation(libs.kotlin.test.junit)
    testImplementation(libs.compose.ui.test)
    testImplementation(compose.desktop.currentOs)
}
tasks.test {
    systemProperty("java.awt.headless", "true")
}
GRADLE
done

cat > automatico/src/test/kotlin/ChatStartup.kt <<'KOTLIN'
package com.ejemplo.chat

import org.koin.core.module.Module

internal fun startChatConsumer(bindings: Module) = startKore { modules(bindings) }
KOTLIN

cat > manual/src/test/kotlin/ChatStartup.kt <<'KOTLIN'
package com.ejemplo.chat

import com.keltam.kore.agent.ui.AgentChatKore
import com.keltam.kore.agent.ui.koinModule
import org.koin.core.context.startKoin
import org.koin.core.module.Module

internal fun startChatConsumer(bindings: Module) = startKoin {
    modules(bindings)
    modules(koreModules)
    modules(AgentChatKore().koinModule)
}
KOTLIN

"$repo/gradlew" -p "$project" --console=plain :automatico:test :manual:test
