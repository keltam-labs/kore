---
title: kore.json
description: Project configuration for the Kore CLI.
---

`kore init` writes `kore.json` at the project root. To find it, the CLI checks the
current directory, then each parent directory in turn.

| Field | Purpose |
|---|---|
| `basePackage` | Required. Base Kotlin package and Android application ID. Use at least two dot-separated segments. Start each with a lowercase letter and use only lowercase letters, digits and underscores. Avoid reserved words. |
| `koreVersion` | Required. Kore version for the templates. If `gradle/libs.versions.toml` declares `kore` under `[versions]`, `kore new` requires an exact match. |
| `name` | Optional name for the project's MCP identity. |
| `targets` | `kore init` lists `android`, `ios` and `desktop`. With `--web`, it adds `web` for JS and Wasm. |
| `web.basePath` | Site path where you publish the web app. Starts and ends with `/`. Defaults to `/`. |
| `deepLinks.scheme` | Custom scheme in lowercase. The CLI rejects `http` and `https`. By default, Kore derives it from `basePackage` by replacing each `_` with `-`. |
| `deepLinks.domains` | Optional list of unique lowercase domains without a scheme, port or path. Empty by default. |
| `mcp.port` | Local bridge port from 1 to 65535. Defaults to 37941. |
| `mcp.module` | Path from the project root to the app module for `kore docs` and `kore mcp`. By default, the CLI uses `apps/main` if it contains a Gradle build script or the project root otherwise. |

`kore init` uses `deepLinks` to generate entry points. If you edit the block later, follow the
[Deep links guide](/kore/guides/deep-links/) to apply the changes to the native files.
See [Development MCP](/kore/guides/mcp/) to enable the bridge.

`kore init Notes --package com.example.notes --web --web-base-path /my-app/` writes the base path to `kore.json` and to the JS and Wasm HTML
files. If you change the field later, update `<base href="…">` in both `index.html` files as well.
