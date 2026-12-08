---
title: kore.json
description: Configuración del proyecto para la CLI de Kore.
---

`kore init` escribe `kore.json` en la raíz. La CLI lo busca hacia arriba desde el directorio actual.
Consulta el [esquema JSON](https://github.com/gucodero/kore/blob/main/doc/kore.schema.json).

| Campo | Uso |
|---|---|
| `basePackage` | Obligatorio. Paquete base de Kotlin e identificador de Android en proyectos generados. |
| `koreVersion` | Obligatorio. Versión de Kore para la que se genera código. Mantenla alineada con el catálogo de Gradle. |
| `name` | Nombre opcional para la identidad MCP del proyecto. |
| `targets` | Targets de la app. `web` habilita la generación para JS y Wasm. |
| `web.basePath` | Ruta del sitio donde se publica la app web. Empieza y termina en `/`. Por defecto `/`. |
| `deepLinks.scheme` | Esquema propio en minúsculas. Por defecto se deriva de `basePackage` cambiando cada `_` por `-`. |
| `deepLinks.domains` | Lista opcional de dominios únicos, en minúsculas, sin esquema, puerto ni camino. Por defecto está vacía. |
| `mcp.port` | Puerto local del puente, de 1 a 65535. Por defecto 37941. |
| `mcp.module` | Ruta del módulo de app relativa a la raíz, como `apps/main`. |

`kore init` usa `deepLinks` al generar los puntos de entrada. Si editas el bloque
después, aplica los cambios a los archivos nativos con la [guía de Deep links](/kore/guias/deep-links/).
Consulta [MCP de desarrollo](/kore/guias/mcp/) para activar el puente.

Con Kore 0.7 o posterior, `kore init --web --web-base-path /mi-app/` escribe la base en
`kore.json` y en el HTML de JS y Wasm. Si cambias el campo después, actualiza también
el `<base href="…">` en ambos archivos `index.html`.
