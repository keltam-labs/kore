# Kore glossary

Use these terms in messages, examples and documentation. When translating, keep API identifiers,
serialized keys and values, error codes, tool names, diagnostic IDs and scenario IDs unchanged.
For example, if you omit `@SerialName`, the protocol may use the class’s fully qualified name.

## Architecture and MVI

| Spanish | English |
|---|---|
| capa de presentación | presentation layer |
| capa de dominio | domain layer |
| capa de datos | data layer |
| módulo de funcionalidad, feature | feature module |
| caso de uso | use case |
| repositorio | repository |
| fuente de datos local, fuente de datos remota | local data source, remote data source |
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
| ViewModel | ViewModel |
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

## Navigation

| Spanish | English |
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

## Compiler, Gradle and agents

| Spanish | English |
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

## Style rules

See [Kotlin code style](style.md) for each rule and its exceptions.

| Id | Spanish | English |
|---|---|---|
| E1 | Si hay dos o más argumentos y al menos uno tiene nombre, escribe uno por línea | Put each argument on its own line if there are two or more and at least one is named |
| E2 | Si la función tiene dos o más parámetros, escribe uno por línea | Put each parameter on its own line if the function has two or more |
| E3 | Los argumentos siempre van nombrados | Always use named arguments |
| E4 | Imports ordenados y sin nombres calificados | Sort imports and avoid fully qualified names in code |
| E5 | Escribe un parámetro por línea en el constructor primario | Put each primary constructor parameter on its own line |
| E6 | Escribe cada anotación en su propia línea antes de la declaración | One annotation per line before the annotated declaration |
| E7 | Línea en blanco entre declaraciones de una clase | Blank line between class members |
| E8 | Usa llaves cuando `if` funciona como sentencia | Always use braces for `if` statements |
| E9 | Evita pasar un `when` como argumento | Avoid `when` expressions as arguments |
| E10 | `public` y `: Unit` explícitos solo en los módulos KMP publicados | Explicit `public` and `: Unit` only in published KMP modules |
| E11 | El contrato de la pantalla se importa con alias | Import the screen contract with aliases |
| E12 | Cadenas de `Modifier`, una llamada por línea | One call per line in `Modifier` chains |
| E13 | Dale al contenido de cada composable su propio bloque | Give composable content its own block |
| E14 | Los argumentos nombrados siguen el orden de la declaración | Pass named arguments in declaration order |
| E15 | Usa cuerpos de expresión solo en las funciones de pantalla y de vista previa | Expression bodies only for Screen and Preview |
| E16 | Una pantalla por archivo | One screen per file |

## Data that stays in Spanish

Keep the speech recognition word lists and the Whisper tests for accented letters and ñ in Spanish.
The same applies to Spanish CLI compatibility examples and Spanish documentation. Agent chat uses
`AgentChatConfig.voiceLanguageTag` for voice input. Its default is `en`.
