# Plan de la 0.2.0: las capas de Clean Architecture

La `0.2.0` es la primera etapa de la [hoja de ruta](hoja-de-ruta.md): anotaciones para los casos de uso, los
repositorios y las fuentes de datos, que el procesador valida al compilar y registra en Koin con el ciclo de vida de
su capa. La comprobación de las dependencias entre capas es de la `0.3.0`, y la CLI, de la `0.4.0`.

## Estado

| Fase | Estado |
|---|---|
| 1. Las anotaciones | Pendiente |
| 2. El procesador | Pendiente |
| 3. Los módulos de prueba y la app de ejemplo | Pendiente |
| 4. La documentación y la `v0.2.0` | Pendiente |

---

## Decisiones tomadas

### Ciclo de vida

Cada anotación dice la capa, y la capa, el ciclo de vida. Nadie elige entre `single` y `factory` a mano:

| Anotación | Capa | Registro en Koin |
|---|---|---|
| `@KoreModel` (ya existe) | Presentación | `viewModel { }` |
| `@UseCase` | Dominio | `factory { }` |
| `@Repository` | Datos | `factory<Interfaz> { Implementación(…) }` |
| `@RemoteDS`, `@LocalDS` y las propias (`@DataSource`) | Datos | `factory { }` |
| `@Api`, `@KtorfitInstance` (ya existen) | Datos | `single { }` |

Los repositorios y las fuentes de datos son `factory`, no `single`: no guardan estado. Lo que hay que compartir
(una caché en memoria, una sesión, los cerrojos que coordinan dos lecturas del mismo dato) va en una clase propia que
la app registra como `single` y que el repositorio pide en su constructor. Un repositorio `single` con estado mutable
termina siendo un gestor global: no se cambia en un test, hay que vaciarlo al cerrar sesión y su contenido depende del
orden de las llamadas.

Los constructores se llenan con las reglas de un `@KoreModel`: `get()`, `get(named(…))` con `@Named`, `getOrNull()`
para un tipo que admite null, y los parámetros con valor por defecto sin pedir.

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
  clase es `SaveAddressResult`. De otro paquete, no se valida.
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
  `ProductRepositoryImpl` implementa `ProductRepository`. Si no la implementa, la compilación falla.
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
artefacto, y las anotaciones no traen dependencias. Tienen retención binaria, para que la `0.3.0` pueda reconocer la
capa de una clase que viene de otro módulo Gradle ya compilado.

Si una clase con `@UseCase`, `@Repository` o una anotación de fuente de datos lleva también `@Factory` o `@Single` de
Koin Annotations, la compilación falla: quedaría registrada dos veces, como pasa hoy con `@KoreModel` y
`@KoinViewModel`.

---

## Fases

Cada fase es una rama y un PR a `main`.

1. **Las anotaciones.** `@UseCase`, `@Repository`, `@DataSource`, `@RemoteDS` y `@LocalDS` en `kore`, con su KDoc
   (las reglas de arriba y un ejemplo), y sus nombres en `KoreNames`.
2. **El procesador.**
   - Un resolver por anotación (`UseCaseResolver`, `RepositoryResolver`, `DataSourceResolver`, que resuelve también
     las anotaciones propias de otro módulo), con cada error `[Kore]` sobre el símbolo que lo causa.
   - El registro en el módulo de Koin de cada módulo Gradle, ordenado: las instancias de Ktorfit, las `@Api`, las
     fuentes de datos, los repositorios, los casos de uso y los ViewModels. Un módulo con solo casos de uso o
     repositorios también necesita su punto de entrada.
   - Tests: la lógica pura de cada regla (los nombres, la búsqueda de `<Base>Result` dentro de los tipos que lo
     envuelven), compilaciones reales con kctfork que corren el registro con Koin (que `get<ProductRepository>()` da
     la implementación y que un `factory` da una instancia nueva cada vez) y un test por cada error.
3. **Los módulos de prueba y la app de ejemplo.**
   - `fixtures/` suma un caso de uso, un repositorio con su fuente remota sobre la `@Api` que ya tiene y una anotación
     de fuente propia declarada en la feature y usada en la app, y los prueba en todos los targets.
   - La app de ejemplo pasa a capas: `NotesRepository` en el dominio, `NotesRepositoryImpl` y `NotesRemoteDS` en
     datos, y un caso de uso con su `<Base>Params` donde haya una regla (agregar una nota que no esté repetida). El
     ViewModel pide el caso de uso y el repositorio, nunca la fuente ni la `@Api`.
4. **La documentación y la `v0.2.0`.** Una sección «Las capas» en la [guía](guia.md), las reglas y los errores
   nuevos en [El procesador](procesador.md), la hoja de ruta al día, la sección `0.2.0` del CHANGELOG y el tag.

---

## Pendiente de decidir

- **`<Base>Params` o `<Base>Result` anidados en el caso de uso** (`SaveAddressUC.Params`): la propuesta es no
  validarlos, como cualquier tipo anidado.
- **Una clase `…Params` o `…Result` en el paquete que no usa ningún caso de uso:** la propuesta es no avisar.
- **El nombre de la interfaz si el repositorio implementa varias** (`ProductRepository` y `Closeable`): la propuesta
  es buscar solo la que se llama como la implementación sin `Impl`, e ignorar las demás.
