# Estilo de código Kotlin

[English](style.md)

Estas reglas se aplican al código de Kore y al que genera la CLI. Spotless usa ktlint y
`.editorconfig` para dar formato al código. El compilador comprueba E3. En cada regla
indicamos qué debes revisar a mano.

## Reglas

### E1 · Argumentos nombrados: uno por línea desde dos

Si una llamada o anotación tiene un solo argumento nombrado, déjalo en la misma línea si cabe.
Si tiene dos o más argumentos y al menos uno tiene nombre, escribe uno por línea. Termina el último
con una coma para poder agregar otro argumento sin modificar la línea anterior.

```kotlin
copy(draft = intent.text)

@Description(value = "Note text")

errorResource(
    error = "Could not load notes",
    cause = e,
)
```

Si la llamada con un solo argumento supera el límite de la línea, divídela igual que una llamada
con varios argumentos. Si cabe, el formateador la vuelve a unir y quita la coma final. Cuando
la firma de una función es larga, puede insertar un salto después de `=` para que el cuerpo de
expresión quepa en la línea siguiente.

La regla `kore:named-argument-wrapping` solo cuenta los argumentos dentro de los paréntesis.
Si la lambda final va fuera, no cuenta. Consulta la excepción para cadenas de `Modifier` en E12.

Para decidir si cabe una expresión, `kore:short-expression` cuenta la sangría y el resto de la
línea. También une condiciones de `if` y operandos cortos. Respeta los comentarios y los bloques
de contenido de E13. Fuera de un composable, puede unir las líneas de una lambda final si su única
llamada ocupa varias líneas por un argumento nombrado. Si la llamada es a `content` o su nombre
empieza con mayúscula, conserva el bloque también fuera de las funciones `@Composable`.

### E2 · Parámetros de una función: uno por línea desde dos

Si la función tiene un solo parámetro, escríbelo en la misma línea. Si tiene dos o más,
escribe uno por línea y agrega una coma al final del último.

```kotlin
fun updateDraft(intent: NotesUiIntent.UpdateDraft) {
    setUiState { copy(draft = intent.text) }
}

@Composable
fun NoteRow(
    note: Note,
    onDelete: () -> Unit,
) {
    …
}
```

ktlint aplica la regla `function-signature` con
`ktlint_function_signature_rule_force_multiline_when_parameter_count_greater_or_equal_than = 2`.

### E3 · Los argumentos siempre van nombrados

Nombra los argumentos de cada llamada, aunque solo haya uno, y sigue la regla E1.

```kotlin
ScreenPreview(uiState = NotesUiState()) {
    NotesScreen()
}

ErrorNotice(message = "Could not delete the note").enable()
```

Estas tres excepciones se aplican en todas las plataformas.

- La lambda final va fuera de los paréntesis, como en `Column(…) { }`. Dentro de los paréntesis,
  nombra también las lambdas.
- El argumento corresponde a un parámetro `vararg`, como en `listOf("a", "b")`. Nombra los demás
  argumentos. Fíjate en la sobrecarga que elige Kotlin. `listOf(element = 1)` recibe un parámetro
  ordinario y `listOf(1, 2)` recibe un `vararg`.
- Kotlin no admite nombres, como en las llamadas a funciones de Java, a funciones sin nombres de
  parámetro estables o a valores de tipo función como `onDelete(note)`.

En los conjuntos de fuentes comunes (`commonMain`, `commonTest` y los intermedios compartidos)
hay otra excepción. Tanto al revisar como al corregir, E3 omite las llamadas a declaraciones `expect`
o `actual`, incluidos los constructores y miembros de clases `expect` o `actual`. Para aplicar esta
excepción, FIR identifica el módulo del archivo que contiene la llamada.
Los nombres pueden variar entre plataformas y un `actual typealias` puede
apuntar a una clase Java en la JVM. Por ejemplo, usa `IllegalStateException("failed")` y
`append(char)` en un `StringBuilder`. Si la biblioteca compilada pierde la marca `actual`, el
verificador reconoce por su nombre calificado los alias de Java que figuran en `platformAliases`.
En las fuentes propias de cada plataforma sí se aplica E3.

E3 comprueba las demás llamadas a la biblioteca estándar (`error(message = "…")`, `require(value = …)`),
los constructores, las anotaciones (`@Description(value = "…")`), los argumentos del supertipo,
las delegaciones `this(…)` y `super(…)` y las entradas de enumeraciones. El verificador FIR usa el
parámetro que K2 identifica para cada argumento. Cada infracción detiene la compilación con un error
como el siguiente.

```text
[Kore] E3: name the argument: `message = …`
```

Si FIR pierde la marca y el nombre varía según la plataforma, desactiva E3 solo en esa llamada
y explica la diferencia en un comentario. Este ejemplo corresponde a `commonMain`.

```kotlin
// Navigation llama al parámetro destinationId en Android y route en los demás targets.
@Suppress("KORE_POSITIONAL_ARGUMENT")
controller.popBackStack(
    controller.graph.id,
    inclusive = true,
)
```

Con Kotlin 2.5.x, los módulos JVM, KMP y Android que aplican `com.keltam.kore` activan E3 por
defecto tanto en producción como en las pruebas. Declarar el complemento en la raíz con `apply false`
o en `pluginManagement` solo lo deja disponible. Si AGP incluye una versión anterior de Kotlin, agrega
`id("org.jetbrains.kotlin.jvm") version "2.5.0" apply false` al bloque `plugins` de la raíz.
Así AGP usa Kotlin 2.5 sin aplicar el complemento de JVM a la app.

El verificador omite los archivos del directorio de compilación del módulo, incluido el código que
genera KSP. Sí revisa los paquetes que se llaman `build` dentro de `src/`. Los fragmentos de Kotlin
dentro de cadenas de texto no cuentan como llamadas del módulo.

El [verificador FIR](../kore-gradle-plugin/kore-named-arguments) forma parte del artefacto
`com.keltam.kore:kore-named-arguments`. Si usas una versión distinta de Kotlin 2.5.x, Kore omite E3
y emite un aviso por compilación. En ese caso, la tarea `koreNameArguments` falla si la ejecutas.
Para silenciar el aviso o corregir el código por etapas, usa `kore { namedArguments = false }`
en los módulos pendientes. Puedes seguir usando el formateador.

En este repositorio, las bibliotecas, el procesador, los módulos de prueba de `fixtures` y las rutas
de la demo aplican `NamedArgumentsPlugin` directamente. El resto de la demo y los módulos del tutorial
activan E3 con el complemento de Kore. Los proyectos de convenciones y herramientas omiten E3.
El complemento de Gradle incluye dos proyectos de estilo, uno por JAR. Ambos usan `kore.publish`.
Gradle resuelve las dependencias con los proyectos locales, así que no hace falta publicar los JAR.
Al compilar el propio verificador, Gradle omite E3.

#### Migrar argumentos con E3

Instala los [requisitos de desarrollo](../README.es.md#desarrollo) y ejecuta cada comando por separado
desde la raíz del repositorio. En macOS, deja iOS activo para incluir sus fuentes.

```bash
./gradlew :kore-gradle-plugin:kore-named-arguments:test
./gradlew koreNameArguments
./gradlew spotlessApply
./gradlew build spotlessCheck
```

Para corregir un solo módulo, indica la ruta completa de la tarea, por ejemplo `:kore:koreNameArguments`.
Usa siempre el nombre completo de la tarea, sin abreviarlo. La tarea activa E3 en modo de corrección
aunque lo hayas desactivado en el DSL. Compila el código de producción y de prueba de las plataformas
disponibles sin reutilizar resultados y genera un informe por módulo en `build/kore/named-arguments.tsv`.
Los demás errores de compilación pueden impedir que termine.

Cada fila indica la ruta del archivo, la posición en unidades de código UTF-16 y el texto que se
insertará (`name = `). Al calcular la posición, FIR omite la marca de orden de bytes (BOM) y cuenta
cada par CRLF como un solo salto de línea.

La tarea revisa todos los informes antes de editar los archivos. Solo acepta archivos `.kt` de los
conjuntos de fuentes de los módulos seleccionados, incluidas las fuentes compartidas. Excluye los
directorios de compilación de todos los proyectos. Descarta los cambios duplicados y falla si dos
módulos o plataformas proponen nombres distintos en la misma posición. También rechaza un archivo
si mezcla tipos de salto de línea o si su fecha de modificación es posterior a la del informe.

Evita editar las fuentes mientras se ejecuta la tarea. Kore inserta los nombres desde el final de
cada archivo hacia el principio y conserva el BOM y los saltos de línea LF o CRLF. Revisa los cambios,
vuelve a activar E3 si lo desactivaste y comprueba que el proyecto compile.

### E5 · Constructores de clase: siempre un parámetro por línea

Escribe cada parámetro del constructor primario en su propia línea y agrega una coma al final, aunque solo haya uno.

```kotlin
data class UpdateFilter(
    val text: String,
) : NotesUiIntent
```

ktlint aplica la regla `class-signature` con
`ktlint_class_signature_rule_force_multiline_when_parameter_count_greater_or_equal_than = 1`.

### E6 · Anotaciones una por línea, antes de lo que anotan

Cada anotación va en su propia línea, también en los parámetros de un constructor.

```kotlin
data class Add(
    @Description(value = "Text to save")
    @NotBlank
    @Length(max = 500)
    val text: String,
) : NotesUiIntent
```

ktlint aplica la regla `annotation`.

### E7 · Línea en blanco entre declaraciones de una clase

Dentro de una clase o interfaz, deja una línea en blanco entre las declaraciones de clases, objetos y funciones.

ktlint aplica la regla `blank-line-before-declaration`.

### E8 · Llaves siempre en un `if` que es sentencia

```kotlin
if (loadId == latestLoad) {
    isLoading = false
}
```

Omite las llaves en expresiones `if`-`else` de una sola línea, como `draft = if (draft == text) "" else draft`.

ktlint aplica la regla `multiline-if-else` y la regla propia `kore:if-statement-braces` para las sentencias.

### E9 · Un `when` no va como argumento

Si necesitas pasar el resultado de un `when` a una función, asígnalo a un `val` y pasa esa variable.
Haz lo mismo si la expresión que evalúa el `when` es una llamada que ocupa varias líneas.

```kotlin
val loadedNotes = when (loaded) {
    is Output.Success -> successResource(data = loaded.data)
    is Output.Failure -> errorResource(
        error = "Could not load notes",
        cause = loaded.error.cause,
    )
}
setUiState { copy(notes = loadedNotes) }
```

Revisa esta regla a mano.

### E10 · `public` y `: Unit` explícitos solo en los módulos KMP publicados

Los módulos KMP publicados de Kore usan *explicit API mode*. `kore-compiler` y `build-logic` no lo usan.
En los ejemplos y en el código que genera la CLI, omite `public` y `: Unit`.

El compilador exige la API explícita en los módulos KMP publicados. Revisa los demás módulos a mano.

### E4 · Imports ordenados y sin nombres calificados

Ordena los imports según el código ASCII, con las mayúsculas primero. Ordena también por paquete
los imports con alias. Deja para el final los grupos `java`, `javax` y `kotlin`, en ese orden.
Importa cada clase y usa su nombre corto.

ktlint aplica `import-ordering`. Revisa a mano que el código no use nombres calificados.

### E11 · El contrato de la pantalla se importa con alias

Define en `<X>Contract.kt` los tipos de la pantalla que implementan `UiState`, `UiIntent`,
`UiEffect` y `UiSubstate`. En el ViewModel y en la pantalla, importa cada tipo con el nombre
de la interfaz de Kore como alias. Así puedes usar los mismos nombres en todas las pantallas
sin confundirlos con `State` de Compose ni con `Intent` de Android. Usa otros alias solo para
resolver conflictos de nombres.

```kotlin
import com.example.notes.NotesUiEffect as UiEffect
import com.example.notes.NotesUiIntent as UiIntent
import com.example.notes.NotesUiState as UiState
import com.example.notes.NotesUiSubstate as UiSubstate

class NotesViewModel(…) : KoreViewModel<UiState, UiIntent, UiEffect>(…) {
    @Action(UiIntent.Reload::class)
    suspend fun load() { … }
}
```

Si la pantalla no tiene efectos, usa `import com.keltam.kore.UiEffect` sin alias. Para los intents,
declara siempre un tipo sellado, aunque no tenga variantes. La interfaz `UiIntent` de Kore no es
sellada, así que no puedes usarla como tipo de intent de un ViewModel con `@KoreModel`.
En el archivo del contrato, importa las interfaces de Kore sin alias.

Revisa los alias a mano o escribe una regla personalizada. El formateador de Kore solo comprueba
el orden de los imports.

### E12 · Cadenas de `Modifier`: una llamada por línea

Si la cadena parte de `Modifier` o del parámetro `modifier` y tiene dos o más llamadas, cada llamada va en su
propia línea, debajo del receptor. Aplica E1 al argumento que contiene la cadena, aunque sea el único.
Si la cadena tiene una sola llamada, déjala en la misma línea.

```kotlin
Column(
    modifier = Modifier
        .padding(paddingValues = padding)
        .fillMaxSize(),
) {
    …
}

Snackbar(modifier = Modifier.padding(all = 16.dp)) {
    …
}
```

La regla `kore:modifier-chain-argument` coloca cada llamada de `Modifier` o `modifier` en su propia
línea. Si pasas la cadena como argumento, también distribuye los argumentos de esa llamada en varias
líneas. Para las demás cadenas, ktlint usa su límite predeterminado.

### E13 · El contenido de un composable siempre en su propio bloque

Escribe cada lambda de contenido en su propio bloque, aunque solo llame a `content()`. Esto incluye
la lambda final y los parámetros como `title` o `label`. Escribe una llamada por línea, sin separarlas
con `;`. Las lambdas de eventos (`onClick`, `onValueChange`) pueden ir en una sola línea si caben.
El formateador conserva los bloques que escribas en varias líneas.

```kotlin
TextButton(onClick = { execUiIntent(intent = UiIntent.Reload) }) {
    Text(text = "Retry")
}
```

Dentro de una función `@Composable`, la regla `kore:composable-content-block` revisa las lambdas
finales o nombradas, incluidas las anidadas. Les da formato si todas sus sentencias llaman a
`content` o a un nombre que empieza con mayúscula. Esto también puede incluir constructores.

### E14 · Los argumentos nombrados siguen el orden de la declaración

Pasa los argumentos en el orden en que la función declara los parámetros. En los composables, sigue
el orden que recomienda Compose. Empieza por los parámetros obligatorios, sigue con
`modifier: Modifier = Modifier` y los opcionales, y deja el contenido para el final.

Revisa esta regla a mano.

### E15 · Cuerpo de expresión solo en la Screen y en la Preview

Para la pantalla, usa `fun <X>Screen() = Stateful<<X>ViewModel> { … }`. Para la vista previa,
usa `fun <X>ScreenPreview() = <Theme> { … }`.
En los demás composables, usa un bloque entre llaves.

Revisa esta regla a mano.

### E16 · Una pantalla por archivo

Separa la pantalla, el ViewModel y el contrato en `<X>Screen.kt`, `<X>ViewModel.kt` y `<X>Contract.kt`.
Guarda los composables privados de la pantalla en `<X>Screen.kt`.

Revisa esta regla a mano.

## Configuración

Instala los [requisitos de desarrollo](../README.es.md#desarrollo) y ejecuta estos comandos desde la raíz.

```bash
./gradlew :kore-gradle-plugin:kore-ktlint-rules:test   # prueba las reglas propias y su combinación con las estándar
./gradlew spotlessApply                    # corrige los archivos
./gradlew spotlessCheck                    # comprueba el resultado sin editarlo
```

La prueba de referencia usa el `.editorconfig` del repositorio para dar formato en memoria a seis
archivos del ejemplo de escritorio. Revisa la pantalla, el ViewModel y el contrato de Notes y
de NotesHelp. El formateador debe dejarlos intactos y no emitir avisos.

Revisa el diff después de aplicar el formato. Corrige a mano los problemas que ktlint no pueda
resolver, como una línea demasiado larga que no sepa dividir. En CI, la tarea `build` del flujo
de trabajo comprueba el formato antes de compilar Kore.

Spotless revisa los archivos `.kt` y `.kts` de los módulos, las compilaciones incluidas y el tutorial.
Excluye los directorios de compilación, el código que genera KSP, las copias que se generan para el
sitio y la CLI con sus plantillas. Consulta las versiones en [el catálogo](../gradle/libs.versions.toml)
y las reglas de estilo en [.editorconfig](../.editorconfig).

Por defecto, el complemento `com.keltam.kore` agrega el formato de Kotlin a Spotless si el módulo
y la raíz carecen de un formato para Kotlin. Esto también se aplica cuando Spotless solo cubre Java
o `misc`. Tanto `check` como `build` comprueban el formato. Si quieres configurarlo más adelante,
usa `kore { formatting = false }`. Esta opción conserva tus formatos y no cambia E3. Para activar el
formato de Kore, quita la opción, ejecuta `./gradlew spotlessApply` y revisa los cambios.

El JAR del complemento de Gradle incluye ese mismo `.editorconfig`. Kore pasa la sección
`[*.{kt,kts}]` a ktlint para los archivos `src/**/*.kt`. Las excepciones por ruta solo se aplican en este repositorio.
ktlint aplica sobre esa base las claves del `.editorconfig` que correspondan a cada archivo. Kore mantiene
desactivadas las reglas estándar `indent`, `string-template-indent` y `chain-method-continuation`.

Para generar llamadas y cuerpos de expresión, la CLI toma `max_line_length` del `.editorconfig` de la raíz
en las secciones `[*]`, `[*.kt]`, `[*.{kt,kts}]` o `[*.{kts,kt}]`. El valor por defecto es 120. Los patrones
por ruta y los archivos de subdirectorios se aplican al pasar ktlint.

Si el módulo o la raíz ya declara un formato Kotlin en Spotless, Kore conserva ese formato sin añadir otro.
Fija `target("src/**/*.kt")` en el módulo o `target("**/src/**/*.kt")` en la raíz. Si usas directorios propios,
inclúyelos también. Si no defines `target`, Spotless puede incluir el código que Kore y KSP generan en
`build/generated` porque Gradle registra ese directorio como fuente de Kotlin.

- **ktlint estándar** aplica las firmas de E2 y E5, el orden de imports de E4, las anotaciones de E6, la separación
  de declaraciones de E7 y los `if` multilínea de E8. También controla las comas finales y el límite de línea
  (120 por defecto). Las ramas de un `when` pueden ir seguidas y combinar expresiones con bloques.
- **Las reglas de Kore** autocorrigen E1, las llaves de E8, las cadenas de `Modifier` y sus argumentos en E12, y las
  lambdas de E13. `kore:chain-method-continuation` delega las demás cadenas en ktlint. `kore:indent` usa la sangría
  estándar de cuatro espacios sin agregar un nivel al llamar al supertipo. Sus argumentos van un nivel por debajo
  de la declaración y el paréntesis de cierre se alinea con ella.
  Se publican como [com.keltam.kore:kore-ktlint-rules](../kore-gradle-plugin/kore-ktlint-rules). Gradle sustituye
  la dependencia de Spotless por el JAR local. No hace falta publicarlo ni instalar ktlint.
- **El compilador** comprueba E3 en los módulos que [aplican E3](#e3--los-argumentos-siempre-van-nombrados).
- **Revisión manual** para los nombres calificados de E4, E9, E11 y E14 a E16. En E10 el compilador exige la
  API explícita en los módulos KMP publicados. Revisa el resto a mano. En E6 revisa también las
  anotaciones sin argumentos que ktlint permite dejar junto a la declaración. En E8 el formateador conserva el
  último `if` con `else` de una lambda porque puede devolver un valor.
