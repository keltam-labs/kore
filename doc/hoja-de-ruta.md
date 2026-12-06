# Hoja de ruta

La `0.1.0` cubre la capa de presentación: el MVI, su registro en Koin y las APIs de Ktorfit. El objetivo siguiente es
que Kore sea un framework MVI **con Clean Architecture**: que el procesador sepa en qué capa está cada clase, infiera
su ciclo de vida en Koin y compruebe al compilar que las dependencias respeten la estructura. Además, una CLI que
genere esa estructura.

Esto es una dirección, no un compromiso: las versiones son tentativas, y cada etapa tendrá su plan con fases (como
[el de la `0.1.0`](plan.md)) cuando empiece. Lo que todavía no está decidido está al final.

## 1. Las capas, con anotaciones (`0.2.0`)

Anotaciones nuevas para las clases de dominio y de datos, que el procesador registra en Koin como hoy registra los
`@KoreModel` y las `@Api`. Cada anotación dice la capa, y la capa dice el ciclo de vida: nadie elige entre `single` y
`factory` a mano.

| Anotación | Qué marca | Ciclo de vida en Koin | Por qué |
|---|---|---|---|
| `@KoreModel` (ya existe) | Un ViewModel | `viewModel { }` | Vive con su pantalla |
| `@UseCase` | Una operación del dominio: una clase con una sola función pública (`operator fun invoke`, `suspend` o que devuelve un `Flow`) | `factory { }` | No guarda estado: una instancia por quien la pide, así nada se filtra entre pantallas |
| `@Repository` | La implementación, en datos, de un repositorio declarado como interfaz en el dominio | `single<Interfaz> { Implementación(…) }` | Guarda caché y comparte datos entre pantallas: uno por app. Kore registra la interfaz, no la implementación |
| `@DataSource` | Una fuente de datos local o remota que usa un repositorio | `single { }` | Envuelve un recurso (una base de datos, un cliente) que se abre una vez |
| `@Api` (ya existe) | Una interfaz de Ktorfit | `single { }` | Ídem |

Los constructores se llenan con las mismas reglas que los de un `@KoreModel`: `get()`, `@Named`, `getOrNull()` para
los tipos que admiten null y los parámetros con valor por defecto sin pedir. Un `@Repository` registra la única
interfaz del dominio que implementa; si implementa más de una, la compilación falla y pide nombrarla.

## 2. La estructura, comprobada al compilar (`0.3.0`)

Con las capas marcadas, el procesador comprueba que las dependencias apunten hacia el dominio:

| Capa | Qué la marca | Puede depender de | No puede depender de |
|---|---|---|---|
| Presentación | `@KoreModel` | Casos de uso | Repositorios, fuentes de datos ni `@Api` |
| Dominio | `@UseCase`, las interfaces de los repositorios y los modelos | Otros casos de uso y las interfaces de los repositorios | Implementaciones, fuentes de datos, `@Api`, ni tipos de Ktor, Ktorfit, Koin, Compose o lifecycle |
| Datos | `@Repository`, `@DataSource` y `@Api` | Fuentes de datos, `@Api` y los modelos del dominio | ViewModels ni casos de uso |

Y además, la forma de cada pieza: un `@UseCase` con una sola función pública, un `@Repository` que implementa una
interfaz del dominio, y cada clase en el paquete (o el módulo) de su capa.

- **Lo que ve.** KSP ve las declaraciones, no el cuerpo de las funciones: la comprobación cubre los constructores,
  los supertipos y las firmas públicas. Una dependencia que se crea a mano dentro de una función queda fuera.
- **Lo estricta que es.** Un argumento de KSP elige el nivel: `off`, `warn` (avisos) o `strict` (errores `[Kore]`,
  como los de hoy), para poder adoptarla de a poco en un proyecto que ya existe.
- **Entre módulos.** El manifiesto de cada feature suma sus casos de uso y repositorios, y la app comprueba que una
  feature use de otra solo su dominio, nunca sus datos.

## 3. Una CLI (`0.4.0`)

Un comando `kore` que genera la estructura, con código que compila y pasa las comprobaciones del procesador desde el
primer momento:

| Comando | Qué genera |
|---|---|
| `kore new feature <nombre>` | El módulo Gradle con la configuración de KSP del README, su `@KoreModule` y los paquetes de cada capa; lo agrega a `settings.gradle.kts` y al `@Kore(modules = …)` de la app |
| `kore new screen <feature> <Nombre>` | `UiState`, `UiIntent`, `UiEffect` y `UiSubstate`, el ViewModel con su `@Action` de inicialización, la pantalla con `Stateful` y su preview, y el test con `kore-test` |
| `kore new usecase <feature> <Nombre>` | El caso de uso y su test |
| `kore new repository <feature> <Nombre>` | La interfaz en el dominio, la implementación en datos y, si se pide, su fuente de datos o su `@Api` |

- **No pisa nada.** Si un archivo ya existe, falla sin escribir; `--dry-run` muestra lo que haría.
- **Sigue al proyecto.** Toma el paquete base, los alias del catálogo y la ubicación de la app de una configuración
  del proyecto, en vez de suponerlos.
- **Va con la librería.** Las plantillas se versionan con Kore, así el código generado corresponde a la versión que
  usa el proyecto.

## Pendiente de decidir

- **Dónde van las anotaciones nuevas:** en `kore`, como las de hoy, o en un artefacto aparte para quien solo quiera
  el MVI.
- **Cómo se reconoce la capa de lo que no lleva anotación** (los modelos, las interfaces de los repositorios): por el
  paquete (`…domain`, `…data`, `…presentation`, configurable) o por el módulo Gradle.
- **El nivel por defecto** de la comprobación de estructura: `warn` facilita adoptarla, `strict` la hace cumplir.
- **Si `@Api` cuenta como fuente de datos** o se envuelve siempre en un `@DataSource`.
- **Cómo se distribuye la CLI:** un binario JVM (por GitHub Releases y Homebrew), uno nativo, o tareas de un plugin de
  Gradle (`./gradlew koreNewFeature`), que no piden instalar nada.
