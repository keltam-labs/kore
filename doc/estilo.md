# Estilo de código Kotlin

Reglas de formato del código de Kore y del que genera la CLI. El formateador (ktlint con `.editorconfig`, conectado
por Spotless) las aplica y las comprueba; las que no puede configurar se indican como «manual».

## Reglas

### E1 · Argumentos nombrados: uno por línea desde dos

Una llamada o anotación con un solo argumento nombrado lo deja en la misma línea. Con dos o más, pone cada argumento
en su propia línea y el último lleva coma final; así, agregar un argumento solo agrega líneas en el diff.

```kotlin
copy(draft = intent.text)

@Description(value = "Texto de la nota")

errorResource(
    error = "No se pudieron cargar las notas",
    cause = e,
)
```

Si una llamada de un solo argumento no entra en la línea, se parte como en el caso de varios.

Formateador: ktlint no trae esta regla; requiere una regla propia.

### E2 · Parámetros de una función: uno por línea desde dos

Una función con un solo parámetro lo deja en la misma línea. Con dos o más, cada parámetro va en su propia línea,
con coma final.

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

Formateador: ktlint `function-signature` con
`ktlint_function_signature_rule_force_multiline_when_parameter_count_greater_or_equal_than = 2`.

### E3 · Los argumentos siempre van nombrados

Toda llamada nombra sus argumentos, aunque tenga uno solo, y aplica E1.

```kotlin
ScreenPreview(uiState = NotesUiState()) {
    NotesScreen()
}

ErrorNotice(message = "No se pudo borrar la nota").enable()
```

Solo quedan sin nombre: la lambda final fuera de los paréntesis (`Column(…) { }`, `setUiState { }`), los argumentos
de un `vararg` (`listOf("a", "b")`, `@Action(A::class, B::class)`) y lo que Kotlin no permite nombrar (funciones de
Java). Todo lo demás se nombra, también la biblioteca estándar: `error(message = "…")`, `require(value = …)`.

Formateador: requiere una regla propia (solo comprueba; no puede corregir sin conocer los nombres).

### E5 · Constructores de clase: siempre un parámetro por línea

El constructor primario de una clase declara cada parámetro en su propia línea, aunque sea uno solo, con coma final.

```kotlin
data class UpdateFilter(
    val text: String,
) : NotesUiIntent
```

Formateador: ktlint `class-signature` con
`ktlint_class_signature_rule_force_multiline_when_parameter_count_greater_or_equal_than = 1`.

### E6 · Anotaciones una por línea, antes de lo que anotan

Cada anotación va en su propia línea, también en los parámetros de un constructor.

```kotlin
data class Add(
    @Description(value = "Texto que se guardará")
    @NotBlank
    @Length(max = 500)
    val text: String,
) : NotesUiIntent
```

Formateador: ktlint `annotation`.

### E7 · Línea en blanco entre declaraciones de una clase

Las clases, objetos y funciones dentro de una clase o interfaz se separan con una línea en blanco.

Formateador: ktlint `blank-line-before-declaration`.

### E8 · Llaves siempre en un `if` que es sentencia

```kotlin
if (loadId == latestLoad) {
    isLoading = false
}
```

Un `if`-`else` usado como expresión de una línea queda sin llaves: `draft = if (draft == text) "" else draft`.

Formateador: ktlint `multiline-if-else` cubre los de varias líneas; los de una línea requieren una regla propia.

### E9 · Un `when` no va como argumento

Un `when` usado como argumento de una llamada pasa a un `val` antes de ella. Lo mismo un sujeto de `when` que es una
llamada partida en varias líneas.

```kotlin
val loadedNotes = when (loaded) {
    is Output.Success -> successResource(data = loaded.data)
    is Output.Failure -> errorResource(
        error = "No se pudieron cargar las notas",
        cause = loaded.error.cause,
    )
}
setUiState { copy(notes = loadedNotes) }
```

Formateador: manual.

### E10 · `public` y `: Unit` explícitos solo en las librerías

Las librerías de Kore usan explicit API mode. En los samples y en el código que genera la CLI no se escriben `public`
ni `: Unit`.

Formateador: el compilador en las librerías; en el resto, manual.

### E4 · Imports ordenados y sin nombres calificados

Los imports van en orden lexicográfico (ASCII: mayúsculas antes que minúsculas; `java`, `javax` y `kotlin` al final)
y el código no usa nombres calificados: se importa la clase.

Formateador: ktlint `import-ordering`; los nombres calificados en el código requieren revisión (manual).

### E11 · El contrato de la pantalla se importa con alias

El contrato de una pantalla (las clases que implementan `UiState`, `UiIntent`, `UiEffect` y `UiSubstate`) vive en
`<X>Contract.kt`. El ViewModel y la Screen lo importan con el nombre de la interfaz de Kore como alias, para que todas
las pantallas se lean igual y sin chocar con `State` de Compose ni con `Intent` de Android. Son los únicos alias
permitidos; fuera de ellos, un alias solo resuelve un choque de nombres.

```kotlin
import com.ejemplo.notas.NotesUiEffect as UiEffect
import com.ejemplo.notas.NotesUiIntent as UiIntent
import com.ejemplo.notas.NotesUiState as UiState
import com.ejemplo.notas.NotesUiSubstate as UiSubstate

class NotesViewModel(…) : KoreViewModel<UiState, UiIntent, UiEffect>(…) {
    @Action(UiIntent.Reload::class)
    suspend fun load() { … }
}
```

Si la pantalla no declara una de esas clases (por ejemplo, no tiene efectos), se importa la interfaz de Kore sin alias
(`import com.keltam.kore.UiEffect`). El archivo del contrato no usa alias: importa las interfaces de Kore.

Formateador: manual (o regla propia).

### E12 · Cadenas de `Modifier`: una llamada por línea

Un `Modifier` con dos o más llamadas pone cada una en su propia línea, debajo de `Modifier`. El argumento que lo
recibe se parte como en E1 aunque sea el único de la llamada. Con una sola llamada queda en línea.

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

Formateador: ktlint `chain-method-continuation` con
`ktlint_chain_method_rule_force_multiline_when_chain_operator_count_greater_or_equal_than = 2` (aplica a toda
cadena, no solo a `Modifier`); el corte del argumento único requiere una regla propia.

### E13 · El contenido de un composable siempre en su propio bloque

La lambda de contenido de un composable (la final y los slots como `title` o `label`) abre un bloque, aunque tenga
una sola llamada. Los lambdas de eventos (`onClick`, `onValueChange`) quedan en línea si caben.

```kotlin
TextButton(onClick = { execUiIntent(intent = UiIntent.Reload) }) {
    Text(text = "Reintentar")
}
```

Formateador: regla propia.

### E14 · Los argumentos nombrados siguen el orden de la declaración

Una llamada pasa sus argumentos en el orden en que la función los declara. Un composable declara sus parámetros como
pide la guía de Compose: obligatorios, `modifier: Modifier = Modifier`, opcionales y el contenido al final.

Formateador: manual.

### E15 · Cuerpo de expresión solo en la Screen y en la Preview

La Screen es `fun <X>Screen() = Stateful<<X>ViewModel> { … }` y la Preview, `fun <X>ScreenPreview() = <Tema> { … }`.
Los demás composables usan cuerpo de bloque.

Formateador: manual.

### E16 · Una pantalla por archivo

`<X>Screen`, `<X>ViewModel` y `<X>Contract` viven cada uno en su archivo, con su nombre. Los composables privados de
una pantalla quedan en el archivo de la Screen.

Formateador: manual (ktlint `filename` comprueba el nombre cuando el archivo tiene una sola declaración).

## Configuración

_Se arma al cerrar las reglas._
