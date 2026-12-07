# Plan de la 0.5.0. El proyecto por defecto, las descripciones y la CLI

La 0.5.0 define cómo se organiza un proyecto Kore, comprueba sus dependencias en Gradle y ofrece una CLI
para crearlo y ampliarlo. Las descripciones de los ViewModels y sus acciones pasan al Kore spec, que la app
puede consultar en ejecución y las herramientas pueden leer como JSON.

El plan recoge las decisiones D1 a D9 y las de metadatos de la especificación de la 0.5.0 del 6 de diciembre
de 2026. El descubrimiento de módulos parte del mecanismo del [plan de la 0.3.0](plan-0.3.0.md).
La [hoja de ruta](hoja-de-ruta.md) da el contexto de la versión.

## Estado

| Fase | Estado |
|---|---|
| 1. Anotaciones, descripciones y Kore spec | Pendiente |
| 2. Capas y comprobación del grafo | Pendiente |
| 3. CLI y plantillas | Pendiente |
| 4. Documentación y release | Pendiente |

## Decisiones tomadas

### La estructura del proyecto

Cada feature se divide en tres proyectos Gradle para que el plugin pueda comprobar los límites entre
dominio, datos y UI (D1). Una feature transversal con reglas propias, como sesión u organizaciones,
tiene la misma estructura (D4). Las piezas técnicas comunes van en `core` y el proyecto por defecto
prescinde de una categoría `shared`.

```text
notas/
├── settings.gradle.kts
├── build-logic/                 # targets y versiones del proyecto
├── apps/
│   └── main/                     # app KMP: App(), NavHost, startKore()
│       ├── androidApp/
│       └── iosApp/
├── core/
│   └── network/
├── navigation/
│   └── routes/
└── features/
    ├── notes/
    │   ├── domain/
    │   ├── data/
    │   ├── ui/
    │   └── fixture/              # opcional, solo para tests
    └── session/
        ├── domain/
        ├── data/
        └── ui/
```

El árbol ilustra la organización. `kore init` incluye Android, iOS y Desktop. Web se agrega con
`--web` (D8).

### El plugin y el grafo

El plugin infiere la feature y la capa de `:features:<f>:{domain,data,ui,fixture}`, y la capa de
`:apps:<a>`, `:core:<x>` y `:navigation:<x>` como `app`, `core` y `navigation`, respectivamente.
`kore { layer(...); feature("...") }` permite declararlas o corregirlas.

| Origen | Dependencias de proyecto permitidas | Restricciones |
|---|---|---|
| `domain` | Solo el `domain` de otras features | Excluye `core`, Compose, Ktor, Ktorfit y lifecycle. |
| `data` | `domain` propio y de otras features, y `core` | Queda fuera el `data` y el `ui` de otras features. |
| `ui` | `domain` propio y de otras features, `navigation` y `core` | Queda fuera el `data` y el `ui` de otras features. |
| `app` | Todas las capas | Las dependencias hacia `fixture` se reservan para configuraciones de test. |
| `fixture` | Solo el `domain` de su feature | Uso exclusivo en configuraciones de test. |
| `core`, `navigation` | Módulos fuera de `features` | Ninguna dependencia a una feature. |

La regla de `fixture` permite a los tests consumir los fakes y builders de su feature. Las dependencias
de producción de una feature siguen las permitidas en su fila.

`koreCheckModules` corre desde `check` y es compatible con la caché de configuración de Gradle. El
diagnóstico identifica el proyecto, la configuración y la dependencia infractora. El modo por módulo
`kore { moduleCheck = Strict | Warn | Off }` permite migrar un proyecto existente por partes. En
proyectos con estructura reconocida se usa `Strict` por defecto (D2).

El plugin configura las dependencias comunes de cada capa para que `build-logic` pueda concentrarse
en los targets y las versiones del proyecto (D3).

| Capa | Configuración del plugin |
|---|---|
| `domain` | `kore-annotations` y, si el código generado lo requiere, `koin-core`. Sin Compose ni runtime MVI. |
| `data` | `kore`, con `kore-ktorfit` opcional. |
| `ui` | `kore` y `kore-compose`. |
| `app` | `app()` y Compose. |

`kore-annotations` lleva `@UseCase`, `@Repository`, `@DataSource`, `@RemoteDS`, `@LocalDS`,
`@Single`, `@Factory` y `@Named`. Así el dominio puede declarar sus componentes sin arrastrar el runtime.
`kore` expone el artefacto con `api` para mantener la compatibilidad. `@KoreModel`, `@Action` y las
interfaces MVI siguen en `kore` para la capa de UI (D5).

### Las descripciones y el Kore spec

`@KoreModel(description = "…")` y `@Action(Intent::class, description = "…")` documentan el ViewModel y
la acción donde se declaran. Ambas descripciones son opcionales y valen `""` por defecto, de modo que el
código existente sigue siendo válido.

KSP genera un Kore spec por módulo con `schemaVersion`. El JSON tiene formato estable y un esquema
documentado. Este recorte ilustra su forma. Los nombres de campos del ejemplo, salvo `schemaVersion`,
son ilustrativos hasta que se cierre el esquema.

```json
{
  "schemaVersion": 1,
  "moduleId": ":features:notes:ui",
  "viewModels": [{
    "name": "ejemplo.notes.NotesViewModel",
    "description": "Edita una nota",
    "uiState": {"fields": {"title": "kotlin.String"}},
    "intents": [{
      "name": "Save",
      "fields": {"title": "kotlin.String"},
      "action": {"name": "save", "description": "Guarda el borrador"}
    }],
    "effects": ["Saved"],
    "substates": []
  }]
}
```

Cada módulo describe los ViewModels por nombre calificado, su descripción, los campos del `UiState`,
los intents con sus campos y tipos, la acción que atiende cada intent con su descripción, los efectos
y los substates. También describe los casos de uso con sus `Params` y `Result`, los repositorios, las
fuentes y las APIs de Ktorfit con método, ruta y tipos cuando KSP pueda leerlos.

La app reúne los specs de todos los módulos descubiertos por el mismo camino que `koreModules`, incluidos
los indirectos que llegan por ese mecanismo. El valor Kotlin generado, por ejemplo `koreSpec`, sirve para
consultas en ejecución. Una tarea del plugin escribe `build/kore/spec.json` para las herramientas de
documentación. **A decidir** el esquema exacto, el nombre definitivo del valor Kotlin y el de la tarea.

### Intents serializables

Un intent se puede despachar desde afuera con un string, como una ruta tipada de Navigation. Así la
documentación, las herramientas y el puente con agentes ejecutan acciones sin conocer las clases.

- **Opcional en la librería, por defecto en lo generado.**
  - Si la jerarquía `UiIntent` de un ViewModel es `@Serializable`, KSP genera su decodificador. Si no, todo
    funciona como antes y el spec marca el ViewModel como no despachable.
  - Las plantillas de la CLI crean intents serializables.
  - El plugin aplica el plugin de serialización en las capas `ui` y `app`.
- **El runtime no suma dependencias.** `kore` define la interfaz de decodificación y el despacho por `type` y `json`,
  que sigue el mismo camino que `dispatch(intent)`. Solo el código generado en el módulo del usuario usa
  kotlinx.serialization.
- **El `type` es el nombre serial:** `@SerialName` si existe, el nombre calificado si no, igual que en Navigation. El
  spec lista el `type` de cada variante concreta y conserva el tipo de la acción en `action.handles`.
  Los campos de los intents serializables usan los nombres de JSON, omiten las propiedades `@Transient`
  e indican con `required: false` cuáles pueden omitirse. Consulta el [esquema](kore-spec.schema.json).
- **Errores.** Un `type` desconocido o un JSON que no corresponde llega por el canal de errores de intents.

#### Descripciones y restricciones

`@Description` documenta la variante y los campos de intents, objetos anidados y `UiState`. Cada variante
publica un `inputSchema` JSON Schema 2020-12. Para resolver sus referencias locales, usa ese objeto como raíz
del esquema. El decodificador generado desactiva `@JsonNames` con `useAlternativeNames = false`. Con la
configuración estricta del despacho, un alias se rechaza como clave desconocida. Usa el nombre publicado,
que respeta `@SerialName`.

Los campos de tipo sellado serializable publican un `oneOf` con una opción por variante concreta. Cada opción
describe un array de dos elementos mediante `prefixItems`. El primero fija el nombre serial con `const`
y el segundo referencia el objeto de la variante con `$ref`. Por ejemplo, `["texto", {"valor":"hola"}]`. El validador selecciona la
variante por su nombre serial y añade `/1` al JSON Pointer antes de recorrer el objeto. El polimorfismo abierto
de interfaces y clases abstractas queda fuera de la validación de variantes. Si KSP ve una subclase con
restricciones en el código fuente del módulo, emite un aviso. Los tipos sin traducción (por ejemplo, clases
con serializer propio) se describen por su tipo Kotlin.

`@Min` y `@Max` usan `Long` para conservar la precisión de los enteros con signo, y `@DecimalMin` y
`@DecimalMax` usan `Double` finito para `Float` y `Double`. Los límites son inclusivos. `@Length` cuenta puntos
de código Unicode, `@Size` cuenta elementos de listas y sets, y `@NotBlank` busca un carácter fuera de la clase
explícita de espacios del esquema. Esa clase coincide con `Char.isWhitespace()` y también se usa para
expandir `\s` y `\S`. Incluye U+0009–U+000D, U+001C–U+0020, U+00A0, U+1680, U+2000–U+200A, U+2028, U+2029,
U+202F, U+205F y U+3000. `@Pattern` busca una coincidencia y KSP comprueba el subconjunto común de
Kotlin Regex y ECMA-262. Admite clases simples, alternancia, grupos y cuantificadores. Usa `\d`, `\w`, `\s` y sus negaciones fuera
de las clases de caracteres. Los flags, lookaround,
referencias a grupos, cuantificadores posesivos y extensiones de motor quedan fuera del subconjunto.
KSP rechaza repeticiones externas sin cota superior (`*`, `+` y `{n,}`) de grupos con cuantificadores
internos o alternativas con prefijos que pueden solaparse. La heurística también considera ambiguas las
alternativas sin prefijo literal, como las que empiezan con una clase de caracteres o un escape.
`@Pattern` requiere `@Length(max = …)` en el mismo campo para acotar la entrada. Si falla `@Length`
o `@NotBlank`, Kore omite `@Pattern`. Cada patrón normalizado se publica en el esquema y se compila
una vez por archivo de despacho generado. KSP emite un error si el tipo de un campo con restricciones
queda sin resolver.

Dentro de la cola compartida, `dispatch(type, json)` valida el JSON recibido después de decodificar
y antes de llamar a la acción. Recorre los campos presentes por sus claves JSON, incluidos los objetos
anidados y los elementos de listas y mapas. Para `@Size`, cuenta los elementos del array recibido,
incluidos los duplicados de un set. Los campos omitidos toman los valores por defecto del código,
que se consideran confiables. Un valor nulo permitido por el tipo omite las restricciones. Ante un fallo,
`UncaughtIntentErrors` recibe una `KoreIntentValidationException` con el tipo y las violaciones, cuyas rutas
usan JSON Pointer. `exec()` y `execUiIntent` siguen enviando valores Kotlin directamente.

### La CLI y los tests generados

La CLI se escribe en Go en `cli/`, con el módulo `github.com/gucodero/kore/cli`. Las plantillas embebidas
viajan con el binario y se versionan con Kore para que la estructura y los comandos correspondan a la
misma versión.

| Comando | Flags definidos | Qué genera |
|---|---|---|
| `kore init` | `--web`, `--dry-run`, `--json` | Proyecto con Android, iOS y Desktop, más Web si se pide. |
| `kore new feature` | `--dry-run`, `--json` | Una feature con las capas del proyecto. |
| `kore new screen` | `--dry-run`, `--json` | Una pantalla en la capa de UI. |
| `kore new usecase` | `--dry-run`, `--json` | Un caso de uso. |
| `kore new repository` | `--dry-run`, `--json` | Un repositorio. |
| `kore new datasource` | `--dry-run`, `--json` | Una fuente de datos. |
| `kore new api` | `--dry-run`, `--json` | Una API de Ktorfit. |
| `kore new test` | `--dry-run`, `--json` | Un test. |

`--dry-run` muestra qué se escribiría sin modificar el proyecto. `--json` devuelve las rutas creadas,
o las previstas en una simulación, de forma que un agente pueda leerlas. La CLI rechaza colisiones antes
de escribir y prescinde de preguntas cuando recibe todos los datos por flags. **A decidir** los flags de
entrada por comando para dar esos datos y la forma exacta de la salida JSON.

Cada componente se genera con su test. Los fakes escritos a mano y los builders van en el módulo
`fixture` opcional (D6), de modo que las plantillas funcionan sin una biblioteca de mocks. Los tests se
nombran con backticks, en español, con ASCII y sin guiones bajos, por ejemplo
`` `Given un borrador When se guarda Then aparece la nota` `` (D7). **A decidir** la alternativa para
cualquier target que no admita el nombre, según lo que muestren las pruebas. El comando `kore new e2e`
con Maestro queda para después de la 0.5.0 (D9), para mantener los E2E fuera de `init`.

## Fases

### 1. Anotaciones, descripciones y Kore spec

- **Entregable.** `kore-annotations`, su exposición desde `kore`, los parámetros de descripción y la
  generación de specs por módulo y app en `kore-compiler`. Esquema documentado y tarea del plugin para
  exportar el JSON de la app.
- **Tests.** Compilar consumidores existentes con `kore` y un dominio con el nuevo artefacto. Probar
  descripciones vacías y explícitas, el contenido de un módulo con cada tipo de declaración y la
  agregación JVM y multiplataforma con dependencias directas e indirectas. Comparar el valor Kotlin
  con el JSON exportado y validar el archivo contra el esquema.
- **Hecho cuando.** La app puede consultar el spec agregado en ejecución y exportar el mismo contenido
  a `build/kore/spec.json`, con salida estable al repetir el build y sin duplicar módulos descubiertos
  por varios caminos.

### 2. Capas y comprobación del grafo

- **Entregable.** Inferencia y configuración por capa, correcciones por DSL y `koreCheckModules` en
  `kore-gradle-plugin`.
- **Tests.** TestKit cubre rutas inferidas y corregidas, configuración por capa, grafos válidos e
  infracciones de cada regla, incluidos fixture en producción y dependencias de dominio prohibidas.
  Ejecutar `check` con los tres modos y repetirlo con `--configuration-cache` para verificar la
  reutilización y el diagnóstico.
- **Hecho cuando.** Un proyecto con la estructura reconocida recibe las dependencias de su capa y
  falla en `check` por cada infracción en modo estricto. `Warn` avisa y `Off` desactiva la comprobación
  del módulo.

### 3. CLI y plantillas

- **Entregable.** Comandos de la CLI, plantillas embebidas con tests, job de integración y
  un `go build` por plataforma (darwin, linux y windows, en amd64 y arm64), además de la
  instalación con `go install`.
- **Tests.** `go test ./...` en `cli/` con archivos golden para `init` y cada generador. Cubrir
  `--web`, simulación, salida JSON, ejecución por flags y colisiones sin escrituras parciales. En CI,
  correr `kore init` seguido de `./gradlew build` en el proyecto generado. Compilar y ejecutar los
  tests con nombres de plantilla en JVM, host Android, JS, Wasm e iOS.
- **Hecho cuando.** El proyecto generado compila, los nombres de test funcionan en cada target o la
  alternativa queda probada y documentada, y se verifica que se pueden empaquetar los binarios y
  compilar la CLI mediante `go install`.

### 4. Documentación y release

- **Entregable.** El sitio explica la organización del proyecto, los comandos y el Kore spec. El
  proyecto generado lleva un `AGENTS.md` con la estructura y los comandos. El sitio publica
  `llms.txt` y `llms-full.txt`. El workflow adjunta los binarios al release y publica el tag del módulo Go.
- **Tests.** Verificar los ejemplos sobre un proyecto recién generado, cotejar las opciones
  documentadas con la ayuda de la CLI, validar el JSON de ejemplo definitivo contra el esquema y
  comprobar que el sitio generado entrega `llms.txt`. Ejecutar los checks de release, incluida la
  publicación local de los artefactos Gradle, y verificar los binarios.
- **Hecho cuando.** Los ejemplos se pueden reproducir, el sitio y el proyecto generado contienen
  la documentación indicada y la v0.5.0 publica los artefactos de Kore y los binarios de la CLI.

## Después de la 0.5.0

- **Pantallas y navegación en el spec.** Identificar qué destino muestra cada ViewModel y a qué ruta
  lleva cada acción para reconstruir los flujos de una feature. **A decidir** si la relación se expresa
  con una anotación en el destino, con `navigatesTo` en `@Action` o detectando efectos de navegación.
- **`kore docs`.** Generar documentación visual de features, pantallas, acciones y flujos a partir
  del spec.
- **Índice para agentes.** Generar fragmentos por pantalla y acción, exportables a JSONL para una base
  vectorial, junto con un `llms.txt` que permita recorrer la documentación.
- **Puente `kore-agent`/MCP.** Usar el spec disponible en tiempo de ejecución para identificar la pantalla
  activa y sus acciones, despachar intents con argumentos JSON y navegar por rutas. El servidor MCP
  se habilita con opt-in explícito en builds de desarrollo y queda deshabilitado por defecto en release.
