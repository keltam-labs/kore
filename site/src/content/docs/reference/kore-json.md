---
title: kore.json
description: Project configuration for the Kore CLI.
---

`kore init` writes `kore.json` at the project root. The CLI looks for it by walking up from the current directory.

| Field | Purpose |
|---|---|
| `basePackage` | Required. Base Kotlin package and Android ID in generated projects. |
| `koreVersion` | Required. Kore version to generate code for. Keep it in sync with the Gradle catalog. |
| `name` | Optional name for the project's MCP identity. |
| `targets` | App targets. `web` enables generation for JS and Wasm. |
| `web.basePath` | Site path where you publish the web app. Starts and ends with `/`. Defaults to `/`. |
| `deepLinks.scheme` | Lowercase custom scheme. By default, Kore derives it from `basePackage` by replacing each `_` with `-`. |
| `deepLinks.domains` | Optional list of unique lowercase domains without a scheme, port or path. Empty by default. |
| `mcp.port` | Local bridge port from 1 to 65535. Defaults to 37941. |
| `mcp.module` | App module path relative to the root, such as `apps/main`. |

`kore init` uses `deepLinks` to generate entry points. If you edit the block later, follow the
[Deep links guide](/kore/guides/deep-links/) to apply the changes to the native files.
See [Development MCP](/kore/guides/mcp/) to enable the bridge.

`kore init --web --web-base-path /mi-app/` writes the base path to `kore.json` and to the JS and Wasm HTML
files. If you change the field later, update `<base href="…">` in both `index.html` files as well.
