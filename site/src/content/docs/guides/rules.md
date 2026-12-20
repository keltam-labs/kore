---
title: Compile-time rules
description: What the plugin and KSP require from your code.
---

Instructions in `AGENTS.md` help the agent choose a structure. The Kore plugin attaches
`koreCheckModules` to `check` and checks dependencies between projects with a recognized layer,
whether declared or inferred. In the `kore { ... }` block, set `moduleCheck` to
`KoreModuleCheck.Strict` (the default, which fails on violations), `KoreModuleCheck.Warn`
(warn) or `KoreModuleCheck.Off` (skip validation). See the
[plugin reference](/kore/reference/plugin/#layers-and-module-checks).

- In this check, a project with a recognized layer **must** follow the dependency rules for other layers.
- Within the same scope, domain projects **must not** depend on data or UI projects.
- A class with `@UseCase` **must** have the suffix `UC` and expose a single public `operator fun invoke`.
- Each view model intent **must** have exactly one compatible action.

See [Multimodule](/kore/guides/multimodule/) to configure module boundaries and
[Diagnostics](/kore/reference/errors/) to find the message and its fix.
