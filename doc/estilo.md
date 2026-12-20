# Estilo de código Kotlin

Reglas del código de Kore y del que genera la CLI. Spotless aplica el formato con ktlint y `.editorconfig`.
El compilador comprueba E3 en Kore. Las reglas que requieren revisión se indican como «manual».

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

Si una llamada de un solo argumento no entra en la línea, se parte como en el caso de varios. Si cabe, el
formateador vuelve a unirlo y quita la coma final. Si la firma de una función es larga y el cuerpo de expresión
cabe en la línea siguiente, puede partir después de `=` para mantener la llamada en una línea.

`kore:short-expression` también une condiciones de `if` y operandos cortos. Cuenta la sangría y el resto de la
línea. Conserva los comentarios y los bloques de contenido de E13. En una lambda final fuera de un composable
puede unir el bloque si su única llamada se partió por el argumento nombrado. Si la llamada es a `content`
o su nombre empieza con mayúscula, conserva el bloque también fuera de funciones `@Composable`.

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

Quedan exentos la lambda final fuera de los paréntesis (`Column(…) { }`), los argumentos de un
parámetro `vararg` (`listOf("a", "b")`) y lo que Kotlin no permite nombrar. Esto incluye las funciones de Java,
las firmas sin nombres de parámetro estables y las llamadas a valores de tipo función como `onDelete(note)`.
Si hay un `vararg`, los demás parámetros siguen la regla. Importa la sobrecarga elegida. Por ejemplo,
`listOf(element = 1)` recibe un parámetro ordinario y `listOf(1, 2)` recibe un `vararg`. Una lambda dentro de
los paréntesis también se nombra.

En los source sets comunes (`commonMain`, `commonTest` y los intermedios compartidos), E3 y el modo fix
eximen las llamadas a declaraciones `expect` o `actual` y a constructores y miembros de clases `expect` o
`actual`. FIR identifica el módulo del archivo que hace la llamada. Los nombres pueden cambiar entre targets
y un `actual typealias` puede apuntar a Java en JVM. Por ejemplo, usa `IllegalStateException("falló")` y
`append(char)` en un `StringBuilder`. Si la biblioteca compilada pierde la marca `actual`, el checker reconoce
por nombre completo los alias a Java enumerados en `platformAliases`. En fuentes de plataforma se mantiene E3.

Se comprueban las demás llamadas a la biblioteca estándar (`error(message = "…")`, `require(value = …)`), los
constructores, las anotaciones (`@Description(value = "…")`), los argumentos del supertipo, las delegaciones
`this(…)` y `super(…)` y las entradas de enum. El checker FIR de Kotlin 2.5.0 usa el parámetro resuelto por K2.
Cada infracción falla la compilación con un error como este.

```text
[Kore] E3: nombra el argumento: `message = …`
```

Si FIR no conserva la marca y el nombre no es portable, suprime E3 solo en esa llamada y explica la
diferencia entre plataformas. Por ejemplo, en `commonMain`:

```kotlin
// Navigation llama al parámetro destinationId en Android y route en los demás targets.
@Suppress("KORE_POSITIONAL_ARGUMENT")
controller.popBackStack(
    controller.graph.id,
    inclusive = true,
)
```

Con Kotlin 2.5.x, cada módulo JVM, KMP o Android que aplica `com.keltam.kore` activa E3 en producción y tests. Declarar el plugin
en la raíz con `apply false` o en `pluginManagement` solo lo deja disponible para los módulos.
Si AGP integra una versión anterior de Kotlin, agrega `id("org.jetbrains.kotlin.jvm") version "2.5.0" apply false`
al bloque `plugins` de la raíz. Así AGP usa el plugin de Kotlin 2.5 sin aplicar el plugin JVM a la app.

Se omiten las fuentes bajo
`build/` del módulo, incluidas las de KSP. Un paquete llamado `build` dentro de `src/` sí se comprueba.
Los fragmentos de Kotlin dentro de cadenas de texto no son llamadas del módulo.

El [checker FIR](../kore-gradle-plugin/kore-named-arguments) se publica como
`com.keltam.kore:kore-named-arguments`. Requiere Kotlin 2.5.x. Con otra versión, Kore omite E3 y avisa una vez por build.
La migración sí falla si la solicitas. Para silenciar el aviso o migrar por etapas, usa
`kore { namedArguments = false }` en cada módulo pendiente. El formateador sigue disponible.

En el repo, las librerías, el procesador, las fixtures y las rutas de la demo aplican directamente
`NamedArgumentsPlugin`. El resto de la demo y los módulos del tutorial reciben E3 por el plugin de Kore.
Los builds de convenciones y de herramientas quedan fuera.
El build incluido del plugin aloja los dos JAR de estilo como proyectos independientes y usa `kore.publish`.
Gradle sustituye sus coordenadas sin publicar y compila el checker sin aplicárselo a sí mismo.

#### Migrar argumentos con E3

Con los [requisitos de desarrollo](../README.md#desarrollo), corre desde la raíz cada comando por separado.
En macOS deja iOS activo para cubrir sus fuentes.

```bash
./gradlew :kore-gradle-plugin:kore-named-arguments:test
./gradlew koreNameArguments
./gradlew spotlessApply
./gradlew build spotlessCheck
```

Usa el nombre completo de la tarea, por ejemplo `:kore:koreNameArguments` para un solo módulo.
La migración activa E3 en modo de corrección incluso si está desactivado en el DSL. Compila los targets
disponibles y los tests, fuerza la ejecución sin reutilizar resultados y prepara un informe nuevo en
`build/kore/named-arguments.tsv` por módulo. Los demás errores de compilación siguen activos.

Cada fila contiene ruta, offset UTF-16 y texto que insertar (`nombre = `). La tarea reúne los informes de los módulos
seleccionados antes de escribir. Solo acepta archivos de sus source sets, incluidas las fuentes compartidas,
y excluye los directorios de compilación de todos los proyectos. Descarta duplicados y falla si dos módulos
o targets proponen nombres distintos en una posición. Inserta desde el final, preserva el BOM y los saltos LF o CRLF.
No edites las fuentes durante la ejecución. Revisa el diff, quita la desactivación temporal y comprueba que el proyecto compila.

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
./gradlew :kore-gradle-plugin:kore-ktlint-rules:test   # prueba las reglas propias y su combinación con las estándar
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

En los módulos que aplican `com.keltam.kore`, el formato Kotlin de Kore se exige por defecto en `check`
y, por tanto, en `build`, incluso si Spotless solo tenía otros formatos como Java o `misc`. Para aplazarlo,
usa `kore { formatting = false }`. Esta opción conserva los formatos propios y no cambia E3. Para migrar,
quita la opción, ejecuta `./gradlew spotlessApply` y revisa los cambios.

En proyectos de usuario, el JAR del plugin de Gradle incluye ese mismo `.editorconfig`. Kore pasa la sección
`[*.{kt,kts}]` a ktlint para los archivos `src/**/*.kt`. Las excepciones de rutas propias del repo no se exportan.
ktlint aplica sobre esa base las claves del `.editorconfig` que correspondan a cada archivo. Kore mantiene
desactivadas las reglas estándar `indent`, `string-template-indent` y `chain-method-continuation`.

Para generar llamadas y cuerpos de expresión, la CLI toma `max_line_length` del `.editorconfig` de la raíz
en las secciones `[*]`, `[*.kt]`, `[*.{kt,kts}]` o `[*.{kts,kt}]`. El valor por defecto es 120. Los patrones
por ruta y los archivos de subdirectorios se aplican al pasar ktlint.

Si el módulo o la raíz ya declara un formato Kotlin en Spotless, Kore conserva ese formato sin añadir otro.
Fija `target("src/**/*.kt")` en el módulo o `target("**/src/**/*.kt")` en la raíz. Si usas directorios propios,
inclúyelos también. El objetivo implícito de Spotless puede incluir las fuentes generadas por Kore y KSP en
`build/generated` porque están registradas como fuentes de Kotlin.

- **ktlint estándar** aplica las firmas de E2 y E5, el orden de imports de E4, las anotaciones de E6, la separación
  de declaraciones de E7 y los `if` multilínea de E8. También controla las comas finales y el límite de línea
  (120 por defecto). Las ramas de un `when` pueden ir seguidas y combinar expresiones con bloques.
- **Las reglas de Kore** autocorrigen E1, las llaves de E8, las cadenas de `Modifier` y sus argumentos en E12, y las
  lambdas de E13. `kore:chain-method-continuation` delega las demás cadenas en ktlint. `kore:indent` usa la sangría
  estándar de cuatro espacios sin agregar un nivel al llamar al supertipo. Sus argumentos van un nivel por debajo
  de la declaración y el paréntesis de cierre se alinea con ella.
  Se publican como [com.keltam.kore:kore-ktlint-rules](../kore-gradle-plugin/kore-ktlint-rules). Gradle sustituye
  la dependencia de Spotless por el JAR local. No hace falta publicarlo ni instalar ktlint.
- **El compilador** comprueba E3 en los módulos indicados [arriba](#migrar-argumentos-con-e3).
- **Revisión manual** para los nombres calificados de E4, E9, E11 y E14 a E16. En E10 el compilador exige la
  API explícita en los módulos KMP publicados. Revisa el resto a mano. En E6 revisa también las
  anotaciones sin argumentos que ktlint permite dejar junto a la declaración. En E8 el formateador conserva el
  último `if` con `else` de una lambda porque puede devolver un valor.
