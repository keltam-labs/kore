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

Si una llamada de un solo argumento no entra en la línea, se parte como en el caso de varios. El formateador
conserva los saltos si el autor ya separó el argumento.

Formateador: regla propia `kore:named-argument-wrapping`. Se activa si al menos un argumento es nombrado.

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

Formateador: manual hasta que el compilador compruebe los nombres y las excepciones de E3.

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

Formateador: ktlint `multiline-if-else` y la regla propia `kore:if-statement-braces` para las sentencias.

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

### E10 · `public` y `: Unit` explícitos solo en los módulos KMP publicados

Los módulos KMP publicados de Kore usan *explicit API mode*. `kore-compiler` y `build-logic` no lo usan.
En los samples y en el código que genera la CLI no se escriben `public` ni `: Unit`.

Formateador: el compilador en los módulos KMP publicados; en el resto, manual.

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

Si la cadena parte de `Modifier` o del parámetro `modifier` y tiene dos o más llamadas, cada llamada va en su
propia línea, debajo del receptor. El argumento que recibe la cadena se parte como en E1 aunque sea el único
de la llamada. Con una sola llamada queda en línea.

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

Formateador: `kore:modifier-chain-argument` separa las llamadas de `Modifier` y `modifier` y parte la lista de
argumentos que recibe la cadena. Las demás cadenas conservan el umbral predeterminado de ktlint.

### E13 · El contenido de un composable siempre en su propio bloque

La lambda de contenido de un composable (la final y los slots como `title` o `label`) abre un bloque, aunque tenga
una sola llamada como `content()`. Si hay varias llamadas de contenido, cada una va en su propia línea, sin
separarlas con `;`. Las lambdas de eventos (`onClick`, `onValueChange`) pueden quedar en línea si caben.
El formateador conserva los bloques que el autor escribió en varias líneas.

```kotlin
TextButton(onClick = { execUiIntent(intent = UiIntent.Reload) }) {
    Text(text = "Reintentar")
}
```

Formateador: `kore:composable-content-block` reconoce una o más llamadas a `content` o a nombres en PascalCase
cuando son las únicas sentencias de una lambda final o nombrada dentro del cuerpo de una función anotada con
`@Composable`, incluso en lambdas anidadas. La convención de nombres también puede coincidir con un constructor.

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

Formateador: manual.

## Configuración

Con los [requisitos de desarrollo](../README.md#desarrollo) instalados, corre estos comandos desde la raíz.

```bash
./gradlew :build-logic:ktlint-rules:test   # prueba las reglas propias y su combinación con las estándar
./gradlew spotlessApply                    # corrige los archivos
./gradlew spotlessCheck                    # comprueba el resultado sin editarlo
```

El test de referencia formatea en memoria los seis archivos de pantalla, ViewModel y contrato de Notas y Ayuda
del sample de escritorio con el `.editorconfig` del repo. Deben quedar idénticos y sin avisos.

Revisa el diff después de aplicar el formato. Los avisos que ktlint no corrige, por ejemplo una línea demasiado
larga que no sabe partir, se resuelven a mano. El job `build` de CI comprueba el formato antes de compilar Kore.

Spotless toma los `.kt` y `.kts` de los módulos, los builds incluidos y el tutorial. Excluye los directorios de
compilación, las fuentes generadas por KSP, las copias generadas para el sitio y la CLI con sus plantillas.
Las versiones están en [el catálogo](../gradle/libs.versions.toml) y el estilo en
[.editorconfig](../.editorconfig).

- **ktlint estándar** aplica las firmas de E2 y E5, el orden de imports de E4, las anotaciones de E6, la separación
  de declaraciones de E7 y los `if` multilínea de E8. También controla las comas finales y el límite de 120 caracteres.
  Las ramas de un `when` pueden ir seguidas y combinar expresiones con bloques.
- **Las reglas de Kore** autocorrigen E1, las llaves de E8, las cadenas de `Modifier` y sus argumentos en E12, y las
  lambdas de E13. `kore:chain-method-continuation` delega las demás cadenas en ktlint. `kore:indent` usa la sangría
  estándar de cuatro espacios sin agregar un nivel al llamar al supertipo. Sus argumentos van un nivel por debajo
  de la declaración y el paréntesis de cierre se alinea con ella.
  Viven en [build-logic/ktlint-rules](../build-logic/ktlint-rules), junto a los plugins del build. Gradle sustituye
  la dependencia de Spotless por el JAR local. No hace falta publicarlo ni instalar ktlint.
- **Revisión manual** para E3, los nombres calificados de E4, E9, E11 y E14 a E16. En E10 el compilador exige la
  API explícita en los módulos KMP publicados. Revisa el resto a mano. En E6 revisa también las
  anotaciones sin argumentos que ktlint permite dejar junto a la declaración. En E8 el formateador conserva el
  último `if` con `else` de una lambda porque puede devolver un valor.
