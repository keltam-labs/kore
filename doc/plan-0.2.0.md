# Plan de la 0.2.0: las capas de Clean Architecture

La `0.2.0` es la primera etapa de la [hoja de ruta](hoja-de-ruta.md): anotaciones para los casos de uso, los
repositorios y las fuentes de datos, que el procesador valida al compilar y registra en Koin con el ciclo de vida de
su capa, y `@Single`, `@Factory` y `@Named` propias de Kore para lo que no tiene capa, así un proyecto no necesita
Koin Annotations. El multimódulo sin configuración es de la `0.3.0`; la comprobación de las dependencias entre capas,
de la `0.4.0`, y la CLI, de la `0.5.0`.

## Estado

| Fase | Estado |
|---|---|
| 1. Las anotaciones | Hecha (#18) |
| 2. El procesador | Hecha (#21) |
| 3. Los módulos de prueba y la app de ejemplo | Hecha (PR pendiente) |
| 4. La documentación y la `v0.2.0` | Pendiente |

---

## Decisiones tomadas

### Ciclo de vida

Cada anotación de capa dice la capa, y la capa, el ciclo de vida. En las clases de una capa nadie elige entre
`single` y `factory` a mano; eso queda para lo que no tiene capa, con `@Single` y `@Factory`:

| Anotación | Capa | Registro en Koin |
|---|---|---|
| `@KoreModel` (ya existe) | Presentación | `viewModel { }` |
| `@UseCase` | Dominio | `factory { }` |
| `@Repository` | Datos | `factory<Interfaz> { Implementación(…) }` |
| `@RemoteDS`, `@LocalDS` y las propias (`@DataSource`) | Datos | `factory { }` |
| `@Api`, `@KtorfitInstance` (ya existen) | Datos | `single { }` |
| `@Single` | Ninguna | `single { }` |
| `@Factory` | Ninguna | `factory { }` |

Los repositorios y las fuentes de datos son `factory`, no `single`: no guardan estado. Lo que hay que compartir
(una caché en memoria, una sesión, los cerrojos que coordinan dos lecturas del mismo dato) va en una clase propia con
`@Single`, que el repositorio pide en su constructor. Un repositorio `single` con estado mutable
termina siendo un gestor global: no se cambia en un test, hay que vaciarlo al cerrar sesión y su contenido depende del
orden de las llamadas.

Los constructores se llenan con las reglas de un `@KoreModel`: `get()`, `get(named(…))` con `@Named`, `getOrNull()`
para un tipo que admite null, y los parámetros con valor por defecto sin pedir.

### `@Single` y `@Factory`

Para lo que no es de una capa pero sí se inyecta: el estado compartido (una caché, la sesión, un coordinador) y los
objetos de terceros (el `HttpClient`, el `Json`, el driver de la base de datos). Son las de Kore, no las de Koin
Annotations, y van sobre una clase o sobre una función de primer nivel:

```kotlin
@Single
class SessionStore(private val settings: Settings) { … }       // single { SessionStore(settings = get()) }

@Single(binds = [Clock::class])
class SystemClock : Clock { … }                                // single { SystemClock() } bind Clock::class

@Single
fun httpClient(engine: HttpClientEngine): HttpClient =         // single<HttpClient> { httpClient(engine = get()) }
    HttpClient(engine) { expectSuccess = true }

@Factory(name = "iso")
fun isoFormatter(): DateFormatter = …                          // factory<DateFormatter>(named("iso")) { isoFormatter() }
```

- **Sobre una clase**, se registra por su clase. Con `binds`, también por cada tipo de la lista, que tiene que ser un
  supertipo de la clase. Una clase concreta, pública o `internal`, no genérica, con un constructor primario.
- **Sobre una función de primer nivel**, se registra por el tipo que devuelve, que se declara explícito y no puede ser
  `Unit` ni admitir null. La función es pública o `internal`, no es de extensión ni genérica, y sus parámetros se
  piden como los de un constructor. Es lo que hace hoy `@KtorfitInstance` para `Ktorfit`, para cualquier tipo.
  `binds` no aplica: el tipo es el que devuelve. Koin llama a la función desde un bloque sin suspensión y necesita
  una clase para registrar, así que tampoco se aceptan funciones `suspend` ni retornos `Nothing`.
  KSP ofrece el tipo resuelto tanto si se escribió como si se infirió. En esta fase se valida ese tipo y la
  declaración explícita queda como convención. Para `@Single`, `@Factory` y `@KtorfitInstance`, el nombre de la
  función debe ser único entre las funciones de primer nivel de su paquete, incluidas las de las dependencias.
  Kore llama a la función por su nombre y omite los argumentos con valor por defecto.
- **`name`** registra con `named("…")`; quien lo pide usa `@Named("…")`. Vacío (por defecto), sin nombre.
- **Una sola anotación de registro por declaración.** `@Single` y `@Factory` no van con otra de Kore (`@KoreModel`,
  `@UseCase`, `@Repository`, una de fuente de datos, `@Api`, `@KtorfitInstance`) ni entre sí: esas ya dicen su ciclo
  de vida. Un repositorio no se hace `single` con `@Single`: su estado va en una clase aparte.
- **Un tipo con el mismo qualifier se registra una vez por módulo Gradle.** La comprobación abarca todo lo que
  Kore registra en el módulo: las instancias de Ktorfit con su nombre, las interfaces de `@Api`, las clases,
  `binds` y retornos de `@Single` y `@Factory` con su `name`, las fuentes de datos, las interfaces de repositorio,
  los casos de uso y los ViewModels. La clave usa la clase que identifica Koin, sin argumentos genéricos, y el
  qualifier, si lo hay. Entre módulos Gradle se comprueban los nombres de las instancias de Ktorfit al compilar
  la app. Para el resto, Koin detecta el conflicto al arrancar.
- **Sin `createdAtStart`:** se crean la primera vez que alguien los pide, como el resto.

### `@Named`

`@Named("…")` de Kore va en un parámetro (de un constructor o de una función con `@Single`, `@Factory` o
`@KtorfitInstance`) y lo pide con `get(named("…"))`. El procesador ya acepta cualquier `@Named` con un `value`, así
que el de Koin Annotations sigue funcionando; el de Kore está para no necesitar esa dependencia.

### `@UseCase`

Una operación del dominio que orquesta o tiene reglas:

```kotlin
@UseCase
class SaveAddressUC(
    private val addresses: AddressRepository,
    private val currentOrganization: GetCurrentOrganizationUC,
) {
    suspend operator fun invoke(contactId: String, params: SaveAddressParams): Result<SaveAddressResult> { … }
}

data class SaveAddressParams(val street: String, val city: String)   // en el paquete del caso de uso
data class SaveAddressResult(val addressId: String, val created: Boolean)
```

Reglas, cada una con su error `[Kore]`:

- **El nombre termina en `UC`.** Lo que va antes es su base: `SaveAddress`.
- **Una sola función pública, `operator fun invoke`**, que puede ser `suspend` y devolver cualquier tipo (también un
  `Flow`). Ninguna otra función ni propiedad pública: lo demás es `private`. Los tipos anidados (un error propio del
  caso de uso) sí se permiten.
- **Los parámetros de `invoke` se mezclan libremente**: primitivos, modelos de otro paquete y clases propias.
- **Una clase propia de parámetros se llama `<Base>Params`.** Si un parámetro de `invoke` es de una clase declarada
  en el mismo paquete que el caso de uso, esa clase es `SaveAddressParams`, y hay a lo sumo una. Una clase de otro
  paquete (un modelo del dominio) no se valida.
- **Una clase propia de resultado se llama `<Base>Result`.** Si el tipo que devuelve `invoke`, o uno de los tipos que
  lo envuelven (`Result<SaveAddressResult>`, `Flow<List<SaveAddressResult>>`), es una clase del mismo paquete, esa
  clase es `SaveAddressResult`. La validación de parámetros y resultados se limita a las clases usadas por `invoke`
  y deja fuera las clases anidadas en el propio caso de uso y las de otros paquetes.
- **Una clase concreta**, pública o `internal`, no genérica, con un constructor primario: Koin la crea con él.

### `@Repository`

Va en la implementación, en datos, y Kore la registra con su interfaz, que vive en el dominio:

```kotlin
interface ProductRepository { suspend fun product(id: String): Product }   // dominio

@Repository
class ProductRepositoryImpl(                                               // datos
    private val remote: ProductRemoteDS,
    private val local: ProductLocalDS,
) : ProductRepository { … }
// factory<ProductRepository> { ProductRepositoryImpl(remote = get(), local = get()) }
```

- **El nombre termina en `RepositoryImpl`**, y la clase implementa una interfaz con el mismo nombre sin `Impl`:
  `ProductRepositoryImpl` implementa `ProductRepository`. Kore busca una única interfaz directa con ese nombre
  simple e ignora las demás, como `Closeable`. Si no encuentra una coincidencia única, la compilación falla.
- **Kore registra la interfaz, no la implementación:** quien pide `ProductRepository` recibe `ProductRepositoryImpl`.
  La implementación no se registra por su clase.
- La interfaz puede estar en otro módulo Gradle (el del dominio): es una referencia de tipo.
- Una clase concreta, pública o `internal`, no genérica, con un constructor primario.

### Las fuentes de datos

`@DataSource` es una meta-anotación: va sobre las anotaciones de cada tipo de fuente, no sobre las clases. Kore trae
dos, y la app puede declarar las suyas, como los alias de `@Api`:

```kotlin
@RemoteDS
class ProductRemoteDS(private val api: ProductApi) { … }   // factory { ProductRemoteDS(api = get()) }

@LocalDS
class ProductLocalDS(private val storage: Storage) { … }

@DataSource
annotation class BluetoothDS                                // una anotación propia, en la app o en otro módulo

@BluetoothDS
class PrinterBluetoothDS(private val adapter: BluetoothAdapter) { … }
```

- **La anotación termina en `DS`, y la clase termina igual que su anotación:** `@RemoteDS` pide `…RemoteDS`,
  `@LocalDS` pide `…LocalDS` y `@BluetoothDS`, `…BluetoothDS`. El tipo de fuente sale del nombre de la anotación, sin
  argumentos.
- Una clase lleva una sola anotación de fuente de datos.
- `@DataSource` tiene retención binaria, así que una anotación propia puede declararse en otro módulo Gradle.
- Una clase concreta, pública o `internal`, no genérica, con un constructor primario.

### Dónde van

Las anotaciones van en `kore`, en el paquete raíz (`com.gucodero.kore`), como las de hoy: quien usa Kore ya tiene ese
artefacto, y las anotaciones no traen dependencias. Tienen retención binaria, para que la `0.4.0` pueda reconocer la
capa de una clase que viene de otro módulo Gradle ya compilado.

Si una declaración con una anotación de registro de Kore lleva también `@Single`, `@Factory` o `@KoinViewModel` de Koin
Annotations, la compilación falla: quedaría registrada dos veces, como pasa hoy con `@KoreModel` y `@KoinViewModel`.
Las de Koin se distinguen de las de Kore por su nombre completo (`org.koin.core.annotation.Single`), no por el corto,
que es el mismo. Para `@KoinViewModel`, el procesador reconoce los paquetes `org.koin.android.annotation` y
`org.koin.core.annotation`.

---

## Fases

Cada fase es una rama y un PR a `main`.

1. **Las anotaciones.** `@UseCase`, `@Repository`, `@DataSource`, `@RemoteDS`, `@LocalDS`, `@Single`, `@Factory` y
   `@Named` en `kore`, con su KDoc (las reglas de arriba y un ejemplo), y sus nombres en `KoreNames`.
2. **El procesador.**
   - Un resolver por anotación (`UseCaseResolver`, `RepositoryResolver`, `DataSourceResolver`, que resuelve también
     las anotaciones propias de otro módulo, y `DefinitionResolver` para `@Single` y `@Factory`, en clases y
     funciones), con cada error `[Kore]` sobre el símbolo que lo causa.
   - El registro en el módulo de Koin de cada módulo Gradle, ordenado: las instancias de Ktorfit, las `@Api`, los
     `@Single` y `@Factory`, las fuentes de datos, los repositorios, los casos de uso y los ViewModels. Un módulo con
     solo casos de uso, repositorios o `@Single` también necesita su punto de entrada.
   - Tests: la lógica pura de cada regla (los nombres, la búsqueda de `<Base>Result` dentro de los tipos que lo
     envuelven), compilaciones reales con kctfork que corren el registro con Koin (que `get<ProductRepository>()` da
     la implementación y que un `factory` da una instancia nueva cada vez, que un `@Single` da siempre la misma, `binds` y `name`) y un
     test por cada error, también el de `@Single` de Koin Annotations junto a una anotación de Kore.
3. **Los módulos de prueba y la app de ejemplo.**
   - `fixtures/` suma un caso de uso, un repositorio con su fuente remota sobre la `@Api` que ya tiene y una anotación
     de fuente propia declarada en la feature y usada en la app, y los prueba en todos los targets.
   - La app de ejemplo pasa a capas: `NotesRepository` en el dominio, `NotesRepositoryImpl` y `NotesRemoteDS` en
     datos, y un caso de uso con su `<Base>Params` donde haya una regla (agregar una nota que no esté repetida). El
     ViewModel pide el caso de uso y el repositorio, nunca la fuente ni la `@Api`. El `HttpClient` del `appModule`
     escrito a mano pasa a una función `@Single`; el `FakeServer` lo siguen pasando la app y el test, que lo quiere sin
     latencia.
4. **La documentación y la `v0.2.0`.** Una sección «Las capas» en la [guía](guia.md), las reglas y los errores
   nuevos en [El procesador](procesador.md), la hoja de ruta al día, la sección `0.2.0` del CHANGELOG y el tag.

---

## Pendiente de decidir

- **La capa de `@Single` y `@Factory` en la `0.4.0`:** quién puede pedirlos. La propuesta es que cualquiera, y que la
  `0.4.0` decida si un ViewModel puede pedir algo que no sea un caso de uso o un repositorio.
