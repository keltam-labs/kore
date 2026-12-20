# Hoja de ruta

[English](roadmap.md)

Kore genera el despacho de intents MVI y los registros de Koin para ViewModels, casos de uso,
repositorios, fuentes de datos y fuentes remotas HTTP. Comprueba la forma de las declaraciones al
compilar. Descubre los módulos por sus pistas y la app los carga con `startKore()`.
La [guía](guide.es.md) recorre estas piezas.

## Red y coordinación

Kore ofrece resultados tipados con `Output<T, E>`, repositorios en cola con `kore-sync` y fuentes
HTTP generadas con `kore-networking`. Consulta el [plan de la 0.9.0](plan-0.9.0.md) y la
[guía de clientes HTTP](guide.es.md#6-clientes-http).

## Dependencias entre capas

Kore aún no comprueba la dirección de las dependencias entre capas. Las reglas propuestas permiten
que la presentación use casos de uso e interfaces de repositorios, mantienen el dominio libre de
infraestructura y dirigen el acceso de los repositorios a las API a través de sus fuentes de datos.
El alcance incluye constructores, supertipos y firmas públicas que KSP puede ver, incluidas las
dependencias entre features.

Quedan dos preguntas abiertas.

- ¿Cómo reconoce Kore la capa de los modelos y las interfaces de repositorios sin anotación?
  Las opciones incluyen paquetes configurables (`…domain`, `…data`, `…presentation`) y módulos Gradle.
- ¿Qué nivel se aplica por defecto? `warn` emite avisos y `strict` hace fallar la compilación.

## CLI

La [CLI de Kore](../cli/README.es.md) genera código que cumple las reglas del procesador.
Estos ejemplos usan los nombres del [CI](../.github/workflows/ci.yml).

| Comando | Qué genera |
|---|---|
| `kore new feature profile` | Módulos Gradle con el plugin de Kore y los paquetes de cada capa, entradas en `settings.gradle.kts` y dependencias de la app |
| `kore new screen profile Detail` | `UiState`, `UiIntent`, `UiEffect`, `UiSubstate`, el ViewModel con su `@Action` de inicialización, la pantalla con `Stateful`, una preview y pruebas del ViewModel y de UI |
| `kore new usecase profile Save --params --result` | Un caso de uso y su prueba con builders de parámetros y resultado |
| `kore new repository profile Profile` | Una interfaz en el dominio, una implementación en datos, una prueba unitaria con mocks y otra de integración |
| `kore new api profile Profile` | Una interfaz `@RemoteDS`, el modelo de dominio, el DTO, el mapper y una prueba con `fakeHttpClient` |

Usa `--dry-run` para revisar los cambios. La CLI protege los archivos existentes por defecto.
`--force` permite reemplazar archivos generados. Una feature nueva siempre requiere un nombre libre.

La CLI lee la configuración de `kore.json` y comprueba la versión de Kore con el catálogo de versiones
si contiene una entrada `kore`. Kore distribuye las plantillas con la CLI.
Consulta la [instalación](../README.es.md#cli) para usar los binarios de Releases o instalar con Go.
