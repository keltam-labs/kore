---
title: Compile-time rules
description: What the plugin and KSP require from your code.
---

Use `AGENTS.md` to guide the agent’s choice of project structure. For each project with a declared
or inferred layer, the Kore plugin makes `check` run `koreCheckModules` to validate dependencies
between recognized layers.

Set `moduleCheck` in `kore { ... }` to control how Gradle handles violations. The default,
`KoreModuleCheck.Strict`, fails the build. `KoreModuleCheck.Warn` reports warnings and
`KoreModuleCheck.Off` skips the check. See the [plugin reference](/kore/reference/plugin/#layers-and-module-checks).

- **Gradle** checks which layers each project can depend on. For example, a `domain` module cannot
  depend on `data` or `ui`, even within the same feature.
- **KSP** requires each `@UseCase` class to end in `UC` and declare exactly one public `operator fun invoke`.
- **KSP** checks that exactly one compatible action handles each concrete intent. An action on a sealed
  parent can cover several variants.

See [Multimodule](/kore/guides/multimodule/) to configure module boundaries and
[Diagnostics](/kore/reference/errors/) to find the message and its fix.
