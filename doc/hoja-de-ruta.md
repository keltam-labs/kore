# Hoja de ruta

La `0.1.0` cubre la capa de presentación: el MVI, su registro en Koin y las APIs de Ktorfit. El objetivo siguiente es
que Kore sea un framework MVI **con Clean Architecture**: que el procesador sepa en qué capa está cada clase, infiera
su ciclo de vida en Koin y compruebe al compilar que las dependencias respeten la estructura. Además, una CLI que
genere esa estructura.

Esto es una dirección, no un compromiso: las versiones son tentativas, y cada etapa tendrá su plan con fases (como
[el de la `0.1.0`](plan.md)) cuando empiece. Lo que todavía no está decidido está al final.

## 1. Las capas, con anotaciones (`0.2.0`): hecha

Los ejemplos y las reglas de cada anotación están en [«Las capas» de la guía](guia.md#5-las-capas).

Anotaciones nuevas para las clases de dominio y de datos, que el procesador registra en Koin como hoy registra los
`@KoreModel` y las `@Api`. Cada anotación de capa dice la capa, y la capa dice el ciclo de vida: nadie elige entre
`single` y `factory` a mano. Lo que no tiene capa lleva `@Single` o `@Factory`, también de Kore.

| Anotación | Qué marca | Ciclo de vida en Koin | Por qué |
|---|---|---|---|
| `@KoreModel` (ya existe) | Un ViewModel | `viewModel { }` | Vive con su pantalla |
| `@UseCase` | Una operación del dominio, `<Nombre>UC`: una sola función pública (`operator fun invoke`), con sus clases propias `<Nombre>Params` y `<Nombre>Result` | `factory { }` | No guarda estado: una instancia por quien la pide, así nada se filtra entre pantallas |
| `@Repository` | La implementación, en datos, `<Nombre>RepositoryImpl`, de la interfaz `<Nombre>Repository` del dominio | `factory<Interfaz> { Implementación(…) }` | No guarda estado: lo compartido (una caché, los cerrojos) va en una clase propia `single`. Kore registra la interfaz, no la implementación |
| `@RemoteDS`, `@LocalDS` y las propias (con `@DataSource`) | Una fuente de datos, `…RemoteDS`, `…LocalDS` o como termine su anotación | `factory { }` | Tampoco guarda estado: el recurso que envuelve (una base de datos, un cliente) es lo `single` |
| `@Api` (ya existe) | Una interfaz de Ktorfit | `single { }` | Envuelve el cliente HTTP, que se crea una vez |
| `@Single` y `@Factory` | Lo que no es de una capa: el estado compartido y los objetos de terceros (el `HttpClient`, el `Json`), en una clase o una función de primer nivel | El que dice la anotación | Son las de Kore: con ellas y `@Named`, un proyecto no necesita Koin Annotations |

Los constructores se llenan con las mismas reglas que los de un `@KoreModel`: `get()`, `@Named`, `getOrNull()` para
los tipos que admiten null y los parámetros con valor por defecto sin pedir. Las reglas de cada anotación, con sus
nombres, están en el [plan de la 0.2.0](plan-0.2.0.md).

## 2. Multimódulo sin configuración (`0.3.0`)

El plan, con la prueba de descubrimiento ya hecha, está en [plan-0.3.0.md](plan-0.3.0.md).

Hoy cada feature declara una clase `@KoreModule` y la app la lista en `@Kore(modules = …)`: dos pasos a mano por
módulo, y si uno se olvida, el módulo de Koin de la feature no se carga. El objetivo es que una feature no declare
nada y que la app solo se marque como app:

```kotlin
// feature/notes/build.gradle.kts
plugins { id("com.gucodero.kore") }

// app/build.gradle.kts
plugins { id("com.gucodero.kore") }
kore { app() }

// Main.kt
startKoin { modules(koreModules) }   // generado: la app y todas sus features
```

- **Descubrimiento en el procesador.** Cada módulo genera, además de su módulo de Koin, una pista en un paquete fijo
  (`com.gucodero.kore.generated`) con un nombre único. Al compilar, el procesador busca las pistas de ese paquete en
  las dependencias del módulo (`getDeclarationsFromPackage` de KSP) y suma sus módulos de Koin. Cada módulo suma los
  de sus dependencias, así la app recibe también las features que le llegan de forma indirecta (con
  `implementation`), que no ve.
- **Un plugin de Gradle, `com.gucodero.kore`.** Aplica KSP, agrega las dependencias de Kore y el procesador donde
  corresponde (en un módulo multiplataforma, `kspCommonMainMetadata` y el orden de sus tareas) y le pasa al
  procesador el nombre único del módulo, sacado de su ruta (`:feature:notes`).
- **La app se sigue marcando** (`kore { app() }`, o un `@Kore` sin lista): las comprobaciones de todo el proyecto
  (que cada `@Api` tenga su instancia de Ktorfit, que ningún nombre se repita) solo tienen sentido arriba de todo.
  Arrancar Koin sigue siendo del proyecto.
- **Lo implícito tiene salida.** Toda feature que la app tenga en su classpath queda registrada;
  `kore { exclude(":feature:x") }` deja una afuera. El orden de los módulos es fijo, por nombre.
- **Compatible.** `@KoreModule` y `@Kore(modules = …)` siguen funcionando, marcadas como obsoletas, y se quitan
  antes de la `1.0`.
- **Primero, una prueba.** `getDeclarationsFromPackage` es experimental: antes de comprometer el diseño, una prueba
  confirma que ve las pistas en las klibs de un módulo multiplataforma (`commonMain`) y en los jars de uno JVM.
- **El plugin se publica** en GitHub Packages, como las librerías: el proyecto agrega ese repositorio, con
  credenciales, en `pluginManagement`.
- **Una demo multimódulo** (la app de ejemplo partida en features, con dependencias indirectas entre ellas) prueba de
  punta a punta que todo se registra sin declarar nada.

## 3. La estructura, comprobada al compilar (`0.4.0`)

Con las capas marcadas, el procesador comprueba que las dependencias apunten hacia el dominio:

| Capa | Qué la marca | Puede depender de | No puede depender de |
|---|---|---|---|
| Presentación | `@KoreModel` | Casos de uso y, para una llamada simple, las interfaces de los repositorios | Implementaciones de repositorios, fuentes de datos ni `@Api` |
| Dominio | `@UseCase`, las interfaces de los repositorios y los modelos | Otros casos de uso y las interfaces de los repositorios | Implementaciones, fuentes de datos, `@Api`, ni tipos de Ktor, Ktorfit, Koin, Compose o lifecycle |
| Datos: repositorios | `@Repository` | Fuentes de datos y las interfaces de otros repositorios | `@Api` (la usa su fuente remota), ViewModels ni casos de uso |
| Datos: fuentes | `@RemoteDS`, `@LocalDS` y las propias | `@Api` y lo que envuelven (una base, un almacenamiento) | Otras fuentes, repositorios, ViewModels ni casos de uso |

La forma de cada pieza (los nombres, la función única de un caso de uso, la interfaz de un repositorio) ya la
comprueba la `0.2.0`; la `0.4.0` suma las dependencias y que cada clase esté en el paquete (o el módulo) de su capa.
Un caso de uso que solo reenvía la llamada a un repositorio no aporta nada: el ViewModel puede pedir la interfaz del
repositorio directamente.

- **Lo que ve.** KSP ve las declaraciones, no el cuerpo de las funciones: la comprobación cubre los constructores,
  los supertipos y las firmas públicas. Una dependencia que se crea a mano dentro de una función queda fuera.
- **Lo estricta que es.** Un argumento de KSP elige el nivel: `off`, `warn` (avisos) o `strict` (errores `[Kore]`,
  como los de hoy), para poder adoptarla de a poco en un proyecto que ya existe.
- **Entre módulos.** El manifiesto de cada feature suma sus casos de uso y repositorios, y la app comprueba que una
  feature use de otra solo su dominio, nunca sus datos.

## 4. Una CLI (`0.5.0`)

Un comando `kore` que genera la estructura, con código que compila y pasa las comprobaciones del procesador desde el
primer momento:

| Comando | Qué genera |
|---|---|
| `kore new feature <nombre>` | El módulo Gradle con el plugin de Kore y los paquetes de cada capa; lo agrega a `settings.gradle.kts` y como dependencia de la app (con la `0.3.0`, la app lo encuentra sola) |
| `kore new screen <feature> <Nombre>` | `UiState`, `UiIntent`, `UiEffect` y `UiSubstate`, el ViewModel con su `@Action` de inicialización, la pantalla con `Stateful` y su preview, y el test con `kore-test` |
| `kore new usecase <feature> <Nombre>` | El caso de uso y su test |
| `kore new repository <feature> <Nombre>` | La interfaz en el dominio, la implementación en datos y, si se pide, su fuente de datos o su `@Api` |

- **No pisa nada.** Si un archivo ya existe, falla sin escribir; `--dry-run` muestra lo que haría.
- **Sigue al proyecto.** Toma el paquete base, los alias del catálogo y la ubicación de la app de una configuración
  del proyecto, en vez de suponerlos.
- **Va con la librería.** Las plantillas se versionan con Kore, así el código generado corresponde a la versión que
  usa el proyecto.

## Pendiente de decidir

- **Cómo se reconoce la capa de lo que no lleva anotación** (los modelos, las interfaces de los repositorios): por el
  paquete (`…domain`, `…data`, `…presentation`, configurable) o por el módulo Gradle.
- **El nivel por defecto** de la comprobación de estructura: `warn` facilita adoptarla, `strict` la hace cumplir.
- **Cómo se distribuye la CLI:** un binario JVM (por GitHub Releases y Homebrew), uno nativo, o tareas del plugin de
  Gradle de la `0.3.0` (`./gradlew koreNewFeature`), que no piden instalar nada.
