#!/usr/bin/env bash
# Ejecutar desde el proyecto Notas generado por el smoke test de la CLI.
set -euo pipefail

kore=${1:?Indica la ruta al binario de Kore}
spec=apps/main/build/kore/kore-spec.json
export GRADLE_OPTS="${GRADLE_OPTS:+$GRADLE_OPTS }-Dorg.gradle.project.kore.ios=false"
"$kore" docs
"$kore" docs --check
# Session hereda MainHost y no configura guards, host compacto ni transición.
jq -e '
  [.modules[].graphs[]? | select(.name == "com.ejemplo.notas.navigation.routes.Session")]
  | if . == [{
    name: "com.ejemplo.notas.navigation.routes.Session",
    shell: "com.ejemplo.notas.navigation.routes.SessionShell",
    guards: [],
    host: "com.gucodero.kore.navigation.MainHost"
  }] then true else error("El registro de Session difiere de la plantilla: \(.)") end
' "$spec"
