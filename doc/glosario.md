# Glosario de Kore

Usa estas equivalencias en mensajes, ejemplos y documentación. Conserva los identificadores de la API,
las claves y los valores serializados, los códigos de error, los nombres de herramientas y los ids de
diagnósticos y escenarios. Sin `@SerialName`, el nombre calificado de una clase puede ser un dato del protocolo.

## Arquitectura y MVI

| Español | Inglés |
|---|---|
| capa de presentación | presentation layer |
| capa de dominio | domain layer |
| capa de datos | data layer |
| módulo de funcionalidad, feature | feature module |
| caso de uso | use case |
| repositorio | repository |
| fuente de datos local, remota | local data source, remote data source |
| cliente HTTP | HTTP client |
| mapeador de DTO | DTO mapper |
| parámetros, resultado | parameters, result |
| inyección de dependencias | dependency injection |
| registro en Koin | Koin registration |
| calificador | qualifier |
| definición sin capa | layerless definition |
| cola por clave | per-key queue |
| cola compartida | shared queue |
| contrato de pantalla | screen contract |
| pantalla | screen |
| modelo de vista | view model (`ViewModel` en la API) |
| estado de la interfaz | UI state |
| intent | intent |
| acción | action |
| despacho de intents | intent dispatch |
| despachar un intent | dispatch an intent |
| efecto de una sola vez | one-off effect |
| subestado, substate | substate |
| señal de la app | app signal |
| estado del recurso | resource state |
| carga, éxito, error | loading, success, error |
| reintento | retry |
| sistema de diseño | design system |
| vista previa | preview |

## Navegación

| Español | Inglés |
|---|---|
| ruta tipada | typed route |
| destino inicial | start destination |
| grafo de navegación | navigation graph |
| host de navegación | navigation host |
| pila de navegación | back stack |
| entrada de la pila | back stack entry |
| volver atrás | go back |
| orden de navegación | navigation command |
| argumento de ruta | route argument |
| enlace profundo, deep link | deep link |
| parámetro de consulta | query parameter |
| guard de navegación | navigation guard |
| redirección | redirect |
| estructura compartida, shell | shell |
| transición | transition |
| diálogo | dialog |
| hoja inferior | bottom sheet |
| historial de navegación | navigation history |
| devolver un resultado | return a result |

## Compilador, Gradle y agentes

| Español | Inglés |
|---|---|
| procesador de símbolos | symbol processor |
| generación de código | code generation |
| declaración | declaration |
| nombre calificado | fully qualified name |
| nombre serial | serial name |
| jerarquía sellada | sealed hierarchy |
| variante concreta | concrete variant |
| discriminador | discriminator |
| campo obligatorio | required field |
| restricción de campo | field constraint |
| argumento nombrado | named argument |
| parámetro de contexto | context parameter |
| diagnóstico, aviso, error | diagnostic, warning, error |
| corrección | fix |
| tiempo de compilación | compile time |
| tiempo de ejecución | runtime |
| conjunto de fuentes | source set |
| tarea de Gradle | Gradle task |
| complemento de Gradle | Gradle plugin |
| descubrimiento de módulos | module discovery |
| especificación de Kore | Kore spec |
| interfaz de línea de comandos | command-line interface (CLI) |
| controlador de la app, driver | driver |
| puente MCP | MCP bridge |
| app depurable | debuggable app |
| agente embebido | embedded agent |
| catálogo de herramientas | tool catalog |
| llamada a herramienta | tool call |
| esquema de entrada | input schema |
| permiso por herramienta | per-tool permission |
| confirmación del usuario | user confirmation |
| tiempo de espera agotado | timeout |
| reconocimiento de voz | speech recognition |
| dictado | dictation |
| turno de voz | voice turn |

## Reglas de estilo

Los códigos son los de [Estilo de Kotlin](estilo.md). La regla completa y sus excepciones se mantienen allí.

| Id | Español | Inglés |
|---|---|---|
| E1 | Argumentos nombrados, uno por línea desde dos | One named argument per line for two or more arguments |
| E2 | Parámetros de función, uno por línea desde dos | One function parameter per line for two or more parameters |
| E3 | Los argumentos siempre van nombrados | Always use named arguments |
| E4 | Imports ordenados y sin nombres calificados | Sort imports and avoid fully qualified names in code |
| E5 | Constructores de clase, siempre un parámetro por línea | One constructor parameter per line |
| E6 | Anotaciones una por línea, antes de lo que anotan | One annotation per line before the annotated declaration |
| E7 | Línea en blanco entre declaraciones de una clase | Blank line between class members |
| E8 | Llaves siempre en un `if` que es sentencia | Always use braces for `if` statements |
| E9 | Un `when` no va como argumento | Avoid `when` expressions as arguments |
| E10 | `public` y `: Unit` explícitos solo en los módulos KMP publicados | Explicit `public` and `: Unit` only in published KMP modules |
| E11 | El contrato de la pantalla se importa con alias | Import the screen contract with aliases |
| E12 | Cadenas de `Modifier`, una llamada por línea | One call per line in `Modifier` chains |
| E13 | El contenido de un composable siempre en su propio bloque | Give composable content its own block |
| E14 | Los argumentos nombrados siguen el orden de la declaración | Pass named arguments in declaration order |
| E15 | Cuerpo de expresión solo en la Screen y en la Preview | Expression bodies only for Screen and Preview |
| E16 | Una pantalla por archivo | One screen per file |

## Datos que se conservan en español

Se mantienen las listas españolas de palabras para reconocimiento de voz, las pruebas de tildes y eñes
de Whisper, los casos históricos de compatibilidad de la CLI y la versión española de la documentación.
El cambio del idioma predeterminado de voz a `en` corresponde a la fase de voz.
