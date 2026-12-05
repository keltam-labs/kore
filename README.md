# Kore

Framework MVI para Kotlin Multiplatform y Compose Multiplatform (Android, iOS, Desktop y Web).

Un procesador KSP escribe el código repetitivo de la capa de presentación: el despacho de cada
intent a su `@Action` y el registro en Koin de los ViewModels y de las APIs de Ktorfit.

| Artefacto | Qué trae |
|---|---|
| `com.gucodero.kore:kore` | Las anotaciones y el runtime MVI: `KoreViewModel`, `UiState`, `UiIntent`, `UiEffect`, `UiSubstate`, `AppSignal`, `ResourceState` |
| `com.gucodero.kore:kore-compose` | La capa de Compose: `Stateful`, los substates (diálogo, bottom sheet, snackbar), `ScreenPreview` |
| `com.gucodero.kore:kore-ktorfit` | `@Api` y `@KtorfitInstance` para registrar APIs de Ktorfit en Koin |
| `com.gucodero.kore:kore-compiler` | El procesador KSP |

En construcción: el plan está en [`doc/plan.md`](doc/plan.md).
