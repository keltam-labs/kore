---
title: kore.json
description: Configuración del proyecto para la CLI de Kore.
---

`kore init` escribe `kore.json` en la raíz del proyecto. La CLI lo busca primero en el
directorio actual y luego en cada directorio superior hasta encontrarlo.

| Campo | Uso |
|---|---|
| `basePackage` | Obligatorio. Paquete base de Kotlin e identificador de la app en Android. Usa dos o más segmentos separados por puntos. Empieza cada uno con una letra minúscula y usa solo minúsculas, dígitos y guiones bajos. Evita las palabras reservadas. |
| `koreVersion` | Obligatorio. Versión de Kore que usan las plantillas. Si `gradle/libs.versions.toml` declara `kore` en `[versions]`, `kore new` exige que las versiones coincidan. |
| `name` | Nombre opcional que identifica al proyecto en MCP. |
| `targets` | `kore init` incluye `android`, `ios` y `desktop`. Con `--web`, agrega `web` para JS y Wasm. |
| `web.basePath` | Ruta donde publicas la app web. Debe empezar y terminar con `/`. El valor predeterminado es `/`. |
| `deepLinks.scheme` | Esquema personalizado en minúsculas. La CLI rechaza `http` y `https`. Por defecto, toma `basePackage` y sustituye cada `_` por `-`. |
| `deepLinks.domains` | Lista opcional de dominios únicos, en minúsculas, sin esquema, puerto ni ruta. Por defecto está vacía. |
| `mcp.port` | Puerto local del puente, de 1 a 65535. El valor predeterminado es 37941. |
| `mcp.module` | Ruta del módulo de la app desde la raíz del proyecto. La usan `kore docs` y `kore mcp`. Por defecto, la CLI usa `apps/main` si allí encuentra un archivo de compilación de Gradle. Si no lo encuentra, usa la raíz del proyecto. |

`kore init` usa `deepLinks` para generar los puntos de entrada. Si modificas ese bloque, sigue la
[guía de enlaces profundos](/kore/es/guides/deep-links/) para actualizar los archivos nativos.
Consulta [MCP de desarrollo](/kore/es/guides/mcp/) para activar el puente.

`kore init Notas --package com.ejemplo.notas --web --web-base-path /mi-app/` guarda la ruta base
en `kore.json` y en los archivos HTML de JS y Wasm. Si cambias `web.basePath`, actualiza también `<base href="…">` en ambos archivos `index.html`.
