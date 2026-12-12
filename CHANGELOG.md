# Registro de cambios

El formato sigue [Keep a Changelog](https://keepachangelog.com/es-ES/1.1.0/) y las versiones siguen el
[versionado semántico](https://semver.org/lang/es/).

## [Sin publicar]

- Kore se traslada a `keltam-labs/kore`. El grupo Maven, el plugin de Gradle y los paquetes Kotlin pasan a
  `com.keltam.kore`, y la guía se publica en <https://docs.keltam.com/kore/>.

## [0.1.0] - {{FECHA}}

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

[0.1.0]: https://github.com/gucodero/kore/releases/tag/v0.1.0
[Sin publicar]: https://github.com/gucodero/kore/compare/v0.1.0...HEAD
