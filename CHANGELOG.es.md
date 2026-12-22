# Registro de cambios

[English](CHANGELOG.md)

El formato sigue [Keep a Changelog](https://keepachangelog.com/es-ES/1.1.0/) y las versiones siguen el
[versionado semántico](https://semver.org/lang/es/).

## [0.3.1] - 2026-12-22

### Cambiado

- Kore se distribuye con una licencia de uso gratuita y el código fuente disponible.
  El repositorio es público y la CLI se instala sin configurar `GOPRIVATE`.

## [0.3.0] - 2026-12-21

### Agregado

- `KoreDriver.route` y `kore_route` indican si un destino admite navegación directa, su esquema de
  argumentos en ese caso y el camino más corto por intents permitidos con el host de cada paso.
  `spec()` y `kore_spec` filtran las pantallas y acciones según la política y las exclusiones del driver.

- `kore-spec` comparte el modelo tipado v4 entre el compilador, el runtime, la navegación y el driver. Se conserva el formato JSON.

- La CLI genera pruebas de pantalla con Compose y Koin en escritorio, de arranque Android con
  Robolectric y de integración con almacenes reales en memoria o `fakeHttpClient`. `kore new api`
  prueba la implementación generada y el mapper en `<X>RemoteDSIntegrationTest`. El CI generado
  ejecuta los tres niveles.

- El plugin de Kore aplica Mokkery 3.7.0 a los tests de KMP, JVM y Android con Kotlin 2.5.x.
  Con Kotlin integrado de AGP 9, declara `id("org.jetbrains.kotlin.jvm") version "2.5.0" apply false` en la raíz.
  `kore { mocks = false }` lo desactiva por módulo. La CLI genera pruebas con mocks de repositorios y fuentes de datos.
  Los builders compartidos por `data` y `ui` van en `fixture` y los de `Params` y `Result` junto al test en `domain`.

- Se publican `com.keltam.kore:kore-named-arguments` y `com.keltam.kore:kore-ktlint-rules`
  con la versión de Kore. El plugin configura Spotless si falta un formato Kotlin.

- `@KoreTheme` marca el tema del design system que la CLI aplica en las previews de las pantallas
  nuevas con `kore new screen`. KSP valida su firma y admite uno por módulo. `kore init` siempre
  genera la raíz de la app con `MaterialTheme`. Para usar tu tema, cámbialo a mano en `App.kt`.
- `kore_screen` incluye la descripción de cada pantalla visible y de los destinos de
  `intents[].navigatesTo`. El esquema de `type` de `kore_navigate` describe los destinos navegables.
- Palabra de activación configurable en `kore-speech`, con saludos y nombres de varias palabras.
- El detector de activación pasa a `AwaitingCommand` al reconocer la frase sola y abrir la espera
  de la orden.
- Activación local con Whisper en Android, iOS y Desktop. Comparte el filtro de voz y el límite de lectura
  del dictado, prepara el modelo al detectar voz y transcribe sin pista. Si la frase llega sola,
  espera hasta tres segundos a que empiece la orden. Une tramos separados por pausas breves y
  termina la escucha si Whisper falla de forma persistente.
- `SpeechAudio` y audio opcional en `SpeechEvent.Final` y `SpeechEvent.Partial`: Whisper entrega el PCM
  de la última ventana transcrita del dictado (hasta 30 s). En la activación, el parcial lleva
  el tramo de la frase y el final añade los tramos que aportan la orden reconocida.
  Se omiten las ventanas sin voz. El detector expone el audio en `AwaitingCommand` y
  `WakeWordMatch`. Las actualizaciones del dictado y del modo voz también llevan audio
  cuando el motor lo proporciona. `SpeechAudio.size` indica cuántas muestras hay y
  `toShortArray()` obtiene una copia.

### Cambiado

- `Handled.effects` pasa de `List<UiEffect>` a `List<KoreDriverEffect>`. `kore_dispatch` conserva el tipo y
  agrega `content` a los efectos serializables cuando la codificación tiene éxito y el destino está permitido.

- `KoreDriver.screens()` devuelve pantallas tipadas y `dispatch` distingue `Rejected` de `Handled` con errores tipados.
  Usa `KoreHostKey` en `dispatch` y `back`, y `history().first()` para leer el historial del `Flow`.
  `KoreDriverScreen` deja de exponer `hostName`. Kotlin incluye hosts sin nombre y las herramientas dan los nombres en `kore_screen`.
  `call(name, arguments)` solo acepta `JsonElement` y usa un objeto vacío por defecto. El JSON de las herramientas se conserva.

- El dictado y el modo voz del chat usan inglés (`en`) por defecto. Para usar español, configura
  `AgentChatConfig(voiceLanguageTag = "es")`.
- **Formato Kotlin obligatorio por defecto.** Si ni el módulo ni la raíz declaran un formato Kotlin en
  Spotless, Kore agrega el suyo y lo exige en `check` y `build`, aunque ya uses Spotless para otros formatos.
  Para aplazarlo por módulo, usa `kore { formatting = false }`. Para migrar, quita esa opción, ejecuta
  `./gradlew spotlessApply` y revisa el diff.
- **E3 activo por defecto.** Con Kotlin 2.5.x, los argumentos posicionales no exentos ahora impiden
  compilar producción y tests. Desactiva la comprobación por módulo con `kore { namedArguments = false }`.
  Para migrar, ejecuta `./gradlew koreNameArguments`, luego `./gradlew spotlessApply`, revisa el diff
  y quita la desactivación. Con otra versión de Kotlin, Kore avisa una vez por build y omite E3.
  La tarea de migración requiere 2.5.x.
- Las plantillas de la CLI pasan directamente por `spotlessCheck` en el workflow generado.

- `kore init` y `kore new` requieren Kore 0.3.0 o superior y admiten las versiones de desarrollo `0.0.0-*`.
- **Rompe compatibilidad.** La pantalla `<X>Screen` ya no recibe el ViewModel ni admite sobrecargas.
  KSP resuelve `<X>ViewModel` con `@KoreModel` en el mismo paquete. Se elimina `Stateful(handlerFactory = …)`
  y queda `Stateful<XViewModel> { … }`. En `koreDestination`, el contenido pasa de `@Composable (VM) -> Unit`
  a `@Composable () -> Unit`. Solo la sobrecarga que recibe `registry` exige `@OptIn(KoreInternalApi::class)`.
- **Rompe compatibilidad.** Se elimina `description` de `@Action` y `@KoreScreen`.
  Mueve el texto a `@Description` en la clase del intent y en la clase de la ruta, respectivamente.
- El Kore spec pasa a `schemaVersion: 4` y conserva `intents[].description` sin `action.description`.
- La preparación compartida de Whisper descarga, verifica y carga el modelo. Cancelar la activación
  libera el micrófono aunque la carga siga en curso. `cancelPreparation()` cancela la tarea compartida.
- El modo voz vuelve a conceder un `finalTimeout` completo al pedir la parada después de
  `Transcribing`. El dictado conserva el plazo iniciado por la primera señal de transcripción.
- La CLI genera pruebas de componentes y de la app con nombres entre backticks en inglés,
  sin guiones bajos, con el formato «Given … when … then …».
- `SpeechEvent.Final` y `SpeechEvent.Partial` conservan el constructor de un argumento
  de 0.2.0. `copy` cambia de firma al incorporar `audio`; recompila los consumidores
  que llamen a ese método.
- El texto final de activación puede reconstruir el saludo y el nombre para identificar
  una orden posterior. El audio conserva la captura original.
- Whisper distingue los fallos recuperables de inferencia por su tipo.
- Voz y red usan la jerarquía Web predeterminada de Kotlin. Red configura Darwin al crearse `iosMain`.
- `KoreModuleHint`, `KoreManifest`, `KoreIntentDecoder`, `koreGraphSpec`, `koreAppSpec` y
  `startKoreMcp` requieren `@OptIn(KoreInternalApi::class)` para su uso directo. KSP y el plugin
  de Gradle incluyen el opt-in en el código generado.

### Corregido

- El ensamblado elimina `action.description` de módulos anteriores y la aprobación de `kore_dispatch` identifica por tipo los intents sin descripción.
- El modo voz pide el final por silencio aunque el motor por tramos reconozca voz por debajo
  del umbral. También entrega el audio nuevo de parciales con texto repetido sin alargar la pausa.
- Whisper reserva la posible activación y entrega enseguida la orden si viene en el mismo tramo.
  Conserva en orden hasta 20 segundos de PCM y 32 tramos posteriores. Solo al descartar
  la candidata retoma la búsqueda con los dos más recientes. Si la cola se desborda antes
  de confirmar la frase, descarta el audio pendiente y la voz en curso hasta la pausa.
  Si la frase llega sola, abre una ventana vacía de tres segundos. Un desborde durante
  la espera o la captura de la orden libera el micrófono de inmediato y termina la escucha
  con `SpeechError.Failed`.
- Cancelar un dictado inactivo en el chat conserva la escucha y el texto parcial del modo voz.
- `safeApiCall` propaga la excepción original cuando contiene un `Error` anidado,
  incluso en un mapper de DTO, y conserva el tratamiento de los rechazos de `fetch` en Web.
- Los diálogos y las hojas se cierran sobre el ViewModel actual. Cambiar de handler o de clase de
  substate descarta el cierre animado pendiente y el estado de apertura del modal anterior.
- Los nuevos snackbars usan la duración individual vigente al entrar en la cola.
- El módulo `fixture` que genera la CLI depende de `kore-output`, así un repositorio del dominio que
  devuelve `Output` compila también en su fake. Tanto `kore init` como
  `kore new repository` agregan `kore-output` al catálogo si falta. Al crear otro repositorio,
  la CLI también agrega la dependencia al `fixture` generado por versiones anteriores.
- El puente MCP cierra la sesión y vuelve a conectarse si vence el plazo de envío de una respuesta.
- La guía MCP distingue los errores de navegación de los despachos con resultados parciales.
  La referencia del spec aclara que el cliente HTTP predeterminado se representa omitiendo `client`.
- El esquema de `kore.json` admite `mcp.module` vacío, rechaza segmentos reservados en `basePackage`
  y permite validar `web.basePath` con el motor de expresiones regulares de Go.
- KSP reporta juntos los errores del constructor de un `@KoreModel`, sus acciones y la cobertura de intents.
- KSP detecta los ViewModels con contenedores inaccesibles y las colisiones de nombres de despacho
  en un mismo paquete. El diagnóstico identifica las declaraciones afectadas.
- Las llamadas generadas para repositorios en cola nombran los argumentos que siguen a un `vararg`.
- KSP rechaza parámetros de contexto en funciones `@Single`, `@Factory`, `@HttpClientInstance`,
  `@Action`, `@KoreScreen` y `@KoreShell`.
- KSP rechaza los nombres formados solo por espacios en `@Single`, `@Factory`, `@HttpClientInstance`
  y `@Named`. La cadena vacía sigue indicando un registro sin calificador.

## [0.2.0] - 2026-12-13

### Añadido

- Capa `Design` para el tema y los componentes comunes, con comprobación de dependencias entre módulos.
- Validación del design system en `ui`, `app` y `design`, con niveles configurables y excepciones mediante
  `@OutsideTheme` con motivo.

### Cambiado

- `:core:design` se infiere como capa `Design` en lugar de `Core`. Este cambio incompatible puede
  causar errores de dependencias o activar la validación de tema en builds existentes. Para conservar
  la capa anterior y desactivar la validación en ese módulo, usa:

  ```kotlin
  import com.keltam.kore.gradle.KoreLayer
  import com.keltam.kore.gradle.KoreModuleCheck

  kore {
      layer(KoreLayer.Core)
      designCheck = KoreModuleCheck.Off
  }
  ```

## [0.1.0] - 2026-12-12

Primera versión comercial, publicada desde `keltam-labs/kore`. El grupo Maven, el plugin de Gradle y los paquetes
Kotlin son `com.keltam.kore`, y la guía está en <https://docs.keltam.com/kore/es/>.

### Añadido

- ViewModels MVI con despacho de intents generado a partir de `@KoreModel` y `@Action` e integración con Compose.
- Organización por features y capas de presentación, dominio y datos, con comprobaciones de estructura.
- Navegación con rutas tipadas, grafos, shells, hosts y deep links en Android, iOS, Desktop y Web.
- Señales de aplicación para comunicar ViewModels mediante `AppSignal` y `onSignal`.
- Resultados tipados con `Output<T, E>` para datos y errores de la app.
- Colas por clave en repositorios con controles para concurrencia y coordinación entre instancias.
- Fuentes de datos HTTP con Ktor, implementaciones para `@RemoteDS` y transformación con `@DtoMapper`.
- Inyección con Koin para ViewModels, casos de uso, repositorios, fuentes de datos y registros declarativos.
- Descubrimiento automático de features y registros entre módulos sin listas manuales.
- Kore spec para describir la app y generar documentación y diagramas con `kore docs`.
- CLI con `kore init` y `kore new` para crear proyectos y piezas de sus capas.
- Agente embebido con permisos por herramienta, driver en proceso y servidor MCP para apps depurables.
- Dictado y modo voz con reconocimiento del navegador o con Whisper en Android, iOS y Desktop.
- `kore-test` para probar ViewModels con tiempo virtual y `fakeHttpClient` para probar HTTP sin red.

[0.3.1]: https://github.com/keltam-labs/kore/releases/tag/v0.3.1
[0.3.0]: https://github.com/keltam-labs/kore/releases/tag/v0.3.0
[0.2.0]: https://github.com/keltam-labs/kore/releases/tag/v0.2.0
[0.1.0]: https://github.com/keltam-labs/kore/releases/tag/v0.1.0
