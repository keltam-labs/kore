# Notas, la app de ejemplo

Una app de escritorio en Compose Multiplatform que usa todo Kore. No se publica: compila y se prueba en el CI junto
con la librería, contra el código de este repo (`project(":kore")`), así que siempre corresponde a la versión de
`main`. La guía que la recorre paso a paso es [Usar Kore](../../doc/guia.md).

```bash
./gradlew :samples:desktop:app:run      # abre la app
./gradlew :samples:desktop:app:test :samples:desktop:notes:test
```

No necesita red: los dos servidores que usa son de mentira, un `MockEngine` de Ktor que responde en memoria con una
demora de 400 ms para que se vea la carga.

## Los módulos

- **`notes`**, la feature (`@KoreModule NotesKore`): en `domain`, `NotesRepository` y `AddNoteUC`, que evita los
  duplicados. En `data`, `NotesRepositoryImpl` delega en `NotesRemoteDS`, que llama a `NotesApi`. La pantalla y
  `NotesViewModel` quedan en presentación: el ViewModel agrega con el caso de uso y lee y borra con el repositorio.
  La feature declara también `ErrorNotice`, un substate global, y la señal `NOTES_CHANGED`.
- **`app`**, la app (`@Kore(modules = [NotesKore::class]) AppKore`): las dos instancias de Ktorfit, la pantalla
  «Acerca de» con su `AboutViewModel`, la raíz de la UI y `main`. Kore registra el `HttpClient` con `@Single`.
  `main` y el test aportan el motor de `FakeServer`, que el test usa sin latencia.

Los dos son módulos Kotlin JVM, así que el procesador va en `ksp(...)`. En un módulo multiplataforma va en
`kspCommonMainMetadata`, como en [`fixtures/`](../../fixtures/README.md) y en el README.

## Qué usa de Kore

| Pieza | Dónde |
|---|---|
| `@KoreModel`, `@Action` (una que atiende dos intents), `setUiState`, `isLoading` | `NotesViewModel`, `AboutViewModel` |
| `ResourceState`: `toLoadMoreOrLoading`, `transform`, `errorResource` y un estado derivado (`visibleNotes`) | `NotesViewModel` |
| Substates: un diálogo, un modal flexible, un snackbar, uno derivado del estado, uno con duración y uno global | `NotesScreen`, `AboutScreen`, `App` |
| Efectos para navegar | `NotesUiEffect.OpenAbout`, `AboutUiEffect.Back` |
| `AppSignal` y `onSignal` entre dos pantallas | «Reiniciar las notas» en `AboutViewModel` → `NotesViewModel` |
| `singleJobHandler` con debounce | El filtro de `NotesViewModel` |
| `Stateful`, `OnInit`, `OnUiEffect`, `isLoading()`, `UiSubstateIsEnabled` | `NotesScreen`, `AboutScreen` |
| `GlobalUiSubstate` | `App` |
| `ScreenPreview` | `NotesScreenPreview` |
| `@Api` en la feature con la instancia por defecto de la app, otra instancia con nombre y un alias de `@Api` | `NotesApi`, `Network.kt` |
| `@KoreModule`, `@Kore` y `koinModules` | `NotesKore`, `AppKore`, `Main.kt` |
| `kore-test`: `runKoreTest`, `awaitIdle`, `collectUiEffects`, tiempo virtual | `NotesViewModelTest` |
| La app entera con Koin, en un test de Compose | `AppTest` |
