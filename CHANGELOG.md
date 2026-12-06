# Changelog

Los cambios de cada versión de Kore. El formato sigue [Keep a Changelog](https://keepachangelog.com/es-ES/1.1.0/) y
las versiones, [Semantic Versioning](https://semver.org/lang/es/). Mientras la versión sea `0.x`, una versión menor
puede romper la API.

## [Sin publicar]

## [0.1.0] - 2026-12-05

La primera versión. Cinco artefactos con la misma versión, en el GitHub Packages de este repo, para Android, iOS
(`iosArm64` e `iosSimulatorArm64`), Desktop (JVM) y Web (`js` y `wasmJs`).

### Añadido

- `kore`: las anotaciones (`@KoreModel`, `@Action`, `@Kore`, `@KoreModule`, `@KoreManifest`) y el runtime MVI:
  `KoreViewModel`, con los marcadores `UiState`, `UiIntent`, `UiEffect` y `UiSubstate`; los substates habilitados a
  mano, con duración o derivados del estado; la carga global; `UncaughtIntentErrors`; `AppSignal` y `onSignal`;
  `ResourceState` con sus funciones; `SingleJobHandler`; y `DispatcherProvider` / `KoreDispatchers`.
- `kore-test`: `runKoreTest`, `awaitIdle`, `awaitCondition` y `collectUiEffects`, para probar un `KoreViewModel` en
  `commonTest` con tiempo virtual.
- `kore-compiler`: el procesador KSP2. Genera el despacho de cada intent a su `@Action`, el módulo de Koin de cada
  módulo Gradle y el manifiesto de cada feature, y hace fallar la compilación si falta o sobra una `@Action`, si un
  punto de entrada está mal declarado o si la app lista una feature que no corrió el procesador.
- `kore-compose`: `Stateful<VM> { }` con sus interactores, `OnInit`, `OnUiEffect`, los componentes de cada substate
  (`DialogUiSubstate`, `BottomSheetUiSubstate`, `FlexModalUiSubstate`, `ModalUiSubstate`, `SnackbarHostUiSubstate`),
  los substates globales (`GlobalUiSubstate`) y `ScreenPreview`.
- `kore-ktorfit`: `@Api` (con alias, también de otro módulo), `@KtorfitInstance` y `@KtorfitManifest`. El procesador
  registra en Koin las APIs de Ktorfit y sus instancias, y la app valida al compilar que cada API tenga la suya.
- La documentación: [Usar Kore](doc/guia.md), [El procesador](doc/procesador.md) y
  [Testear un ViewModel](doc/testear.md), y la app de ejemplo de [`samples/desktop`](samples/desktop/README.md).

[Sin publicar]: https://github.com/gucodero/kore/compare/v0.1.0...HEAD
[0.1.0]: https://github.com/gucodero/kore/releases/tag/v0.1.0
