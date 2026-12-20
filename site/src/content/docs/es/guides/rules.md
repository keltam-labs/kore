---
title: Reglas de compilación
description: Qué tiene que cumplir el código para que lo acepten el plugin y KSP.
---

Una instrucción en `AGENTS.md` ayuda al agente a elegir una estructura. El plugin de Kore engancha
`koreCheckModules` a `check` y comprueba las dependencias entre proyectos con capa reconocida, ya sea
declarada o inferida. En el bloque `kore { ... }`, configura `moduleCheck` con `KoreModuleCheck.Strict`
(falla ante infracciones y es el valor por defecto), `KoreModuleCheck.Warn` (avisa) o
`KoreModuleCheck.Off` (omite la validación). Consulta la
[referencia del plugin](/kore/es/reference/plugin/#capas-y-comprobación-de-módulos).

- En esa comprobación, un proyecto con capa reconocida **debe** respetar las dependencias permitidas hacia otras capas.
- Bajo el mismo alcance, el dominio **no debe** depender de proyectos de datos ni de UI.
- Una clase con `@UseCase` **debe** llevar el sufijo `UC` y exponer un único `operator fun invoke` público.
- Un intent de un ViewModel **debe** estar cubierto por una sola acción compatible.

Consulta [Multimódulo](/kore/es/guides/multimodule/) para configurar los límites entre módulos y
[Diagnósticos](/kore/es/reference/errors/) para ubicar el mensaje y su corrección.
