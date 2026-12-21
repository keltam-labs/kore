# Hoja de ruta

[English](roadmap.md)

Al compilar, Kore comprueba tus declaraciones y usa las pistas de KSP para encontrar los registros
de Koin en otros módulos. También genera el código que despacha los intents de MVI y registra en Koin
los ViewModels, casos de uso, repositorios y fuentes de datos. Para cargar los módulos,
llama a `startKore()`. La [guía](guide.es.md) explica cada paso.

## Red y coordinación

Usa `Output<T, E>` para indicar qué datos o errores puede devolver una operación y `kore-sync`
para poner en cola las llamadas a repositorios. Con `kore-networking`, las fuentes de datos que
KSP genera a partir de interfaces `@RemoteDS` pueden hacer peticiones HTTP. Consulta el
[plan de la versión 0.9.0](plan-0.9.0.md) y la [guía de clientes HTTP](guide.es.md#6-clientes-http).

## Dependencias entre capas

Si declaras la capa de un módulo o Kore la deduce de la ruta, Gradle ejecuta `koreCheckModules`
como parte de `check`. Por ejemplo, el módulo `ui` de una feature puede depender del módulo `domain`
de otra, pero no de sus módulos `ui` ni `data`.

Por defecto, `moduleCheck` usa `KoreModuleCheck.Strict` y la compilación falla si alguna dependencia
infringe una regla. Con `KoreModuleCheck.Warn` recibes avisos y con `KoreModuleCheck.Off` desactivas
la validación. La tarea guarda el informe en `build/reports/kore/modules.txt` dentro del módulo.

Kore revisa las dependencias entre proyectos que declaras en Gradle. KSP no comprueba qué capas
usan los constructores, los supertipos ni las firmas públicas, ni dentro de una feature ni entre
features. Según la propuesta para el código fuente, la capa de presentación podría usar casos de uso
e interfaces de repositorios. El dominio quedaría libre de dependencias de infraestructura y los
repositorios tendrían que acceder a las API por medio de fuentes de datos.

Quedan dos preguntas abiertas sobre esa propuesta.

- ¿Cómo identificar la capa de los modelos y las interfaces de repositorios sin anotaciones?
  Se podrían usar nombres de paquetes configurables (`…domain`, `…data`, `…presentation`) o módulos de Gradle.
- ¿Qué debería ocurrir por defecto al infringir una regla? Una opción es emitir un aviso (`warn`)
  y la otra es hacer fallar la compilación (`strict`).

## CLI

La [CLI de Kore](../cli/README.es.md) genera código que cumple las reglas del procesador.
Los ejemplos usan los mismos nombres que las [pruebas de integración continua](../.github/workflows/ci.yml).

| Comando | Qué genera |
|---|---|
| `kore new feature profile` | Los módulos `domain`, `data` y `ui` con el complemento de Kore y un `namespace` de Android por capa, entradas en `settings.gradle.kts` y dependencias de la app |
| `kore new screen profile Detail` | `DetailRoute`, el contrato de pantalla (`DetailUiState`, `DetailUiIntent`, `DetailUiEffect`), un ViewModel con `@Action` para `Increment`, una pantalla con `Stateful`, su vista previa y pruebas del ViewModel y de la pantalla |
| `kore new usecase profile Save --params --result` | `SaveUC` y su prueba con funciones para crear `SaveUC.Params` y `SaveUC.Result` |
| `kore new repository profile Profile` | Una interfaz en `domain`, su implementación en `data`, una prueba unitaria con mocks, otra de integración y una función compartida para crear datos de prueba en `fixture` (Kore crea el módulo si hace falta) |
| `kore new api profile Profile` | Una interfaz `@RemoteDS`, el modelo de dominio, el DTO, el mapeador y una prueba con `fakeHttpClient` |

El contrato del contador no declara ningún `UiSubstate`. Agrégalo si tu pantalla necesita subestados.

Usa `--dry-run` para revisar los cambios. La CLI puede actualizar archivos del proyecto como
`settings.gradle.kts`. Si el archivo que va a crear ya existe, solo lo reemplaza con `--force`.
El nombre de la feature debe ser único aun con `--force`.

La CLI incluye las plantillas y lee la configuración de `kore.json`. Si defines `kore`
en la sección `[versions]` de `gradle/libs.versions.toml`, su valor debe coincidir con `koreVersion`
en `kore.json`.
Consulta las [instrucciones de instalación](../README.es.md#cli) para descargar los binarios de
Releases o instalar la CLI con Go.
