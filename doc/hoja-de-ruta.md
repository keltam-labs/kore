# Hoja de ruta

Kore genera el despacho MVI y los registros de Koin para ViewModels, casos de uso, repositorios, fuentes de datos
y fuentes remotas HTTP. Comprueba la forma de las declaraciones al compilar. Descubre los módulos por sus pistas y la
app los carga con `startKore()`. La [guía](guia.md) recorre estas piezas.

## 0.8.0. Voz y chat del agente

El [plan de la 0.8.0](plan-0.8.0.md) incorpora dos módulos opcionales. `kore-speech` ofrece dictado y
modo voz con envío al detectar silencio. Usa Whisper local en Android, iOS y Desktop y Web Speech API
en JS y Wasm. `kore-agent-ui` añade el ViewModel y los componentes para montar el chat como burbuja,
panel o contenido embebido, con confirmación configurable para acciones que modifican la app. La muestra
Desktop lo integra sobre Notas.

## 0.9.0. Red y coordinación

El [plan de la 0.9.0](plan-0.9.0.md) propone resultados tipados con `kore-output`, repositorios
en cola con `kore-sync` y fuentes de datos remotas generadas sobre Ktor con
`kore-networking`.

## Comprobación de la estructura

El trabajo pendiente es comprobar la dirección de las dependencias entre capas. La presentación podrá usar casos de
uso e interfaces de repositorios. El dominio quedará libre de infraestructura y las implementaciones de repositorios
accederán a las APIs por medio de sus fuentes de datos. La comprobación abarcará constructores, supertipos y firmas
públicas que KSP puede ver, incluidas las dependencias entre features.

## Una CLI

Un comando `kore` que genera la estructura, con código que compila y pasa las comprobaciones del procesador:

| Comando | Qué genera |
|---|---|
| `kore new feature <nombre>` | El módulo Gradle con el plugin de Kore y los paquetes de cada capa; lo agrega a `settings.gradle.kts` y como dependencia de la app |
| `kore new screen <feature> <Nombre>` | `UiState`, `UiIntent`, `UiEffect` y `UiSubstate`, el ViewModel con su `@Action` de inicialización, la pantalla con `Stateful` y su preview, y el test con `kore-test` |
| `kore new usecase <feature> <Nombre>` | El caso de uso y su test |
| `kore new repository <feature> <Nombre>` | La interfaz en el dominio, la implementación en datos y sus pruebas con un repositorio simulado |
| `kore new api <feature> <Nombre>` | Una interfaz `@RemoteDS`, el modelo de dominio, el DTO, el mapper y la prueba con `fakeHttpClient` |

- **No pisa nada.** Si un archivo ya existe, falla sin escribir; `--dry-run` muestra lo que haría.
- **Sigue al proyecto.** Toma el paquete base, los alias del catálogo y la ubicación de la app de una configuración
  del proyecto, en vez de suponerlos.
- **Va con la librería.** Las plantillas se versionan con Kore, así el código generado corresponde a la versión que
  usa el proyecto.

## Pendiente de decidir

- **Cómo se reconoce la capa de lo que no lleva anotación** (los modelos, las interfaces de los repositorios): por el
  paquete (`…domain`, `…data`, `…presentation`, configurable) o por el módulo Gradle.
- **El nivel por defecto** de la comprobación de estructura. `warn` emite avisos y `strict` hace fallar la compilación si se incumple una regla.
- **Cómo se distribuye la CLI:** un binario JVM (por GitHub Releases y Homebrew), uno nativo, o tareas del plugin de
  Gradle (`./gradlew koreNewFeature`), que no piden instalar nada.
