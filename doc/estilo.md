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

La convención interna `kore.named-arguments` se aplica a las compilaciones de producción y de test de las
librerías, `kore-compiler`, las fixtures y el sample de escritorio. Se omiten las fuentes bajo el directorio
`build/` del módulo, incluidas las de KSP. Un paquete llamado `build` dentro de `src/` sí se comprueba.
Los fragmentos de Kotlin dentro de cadenas de texto no son llamadas del módulo.

El JAR de [named-arguments](../build-logic/named-arguments) vive separado de las convenciones para que el
compilador aporte las clases de FIR. Gradle lo resuelve por sustitución del build incluido. No se publica.
Los tutoriales quedan fuera incluso con `-Pkore.tutorial=true`. Para activarlo en sus builds independientes
habría que incluir `build-logic` para resolver tanto la convención como el JAR y aplicar la convención en cada
módulo. En `kore-gradle-plugin` faltaría incluirlo también para sustituir el JAR y aplicar la convención.
En `build-logic` habría que arrancar con el checker ya compilado y coordinar la versión de Kotlin de
`kotlin-dsl` con la de FIR para evitar que el plugin dependa de su propia compilación.

#### Migrar argumentos con E3

Desde la raíz, usa Python 3 y los [requisitos de desarrollo](../README.md#desarrollo). En macOS deja iOS activo
para cubrir sus fuentes. El informe debe tener extensión `.tsv`. Empieza con un archivo vacío y no edites las fuentes
entre la compilación y el script. Cada compilación valida las filas de E3 antes de agregar las suyas.

```bash
./gradlew :build-logic:named-arguments:test
mkdir -p build
: > build/e3.tsv
./gradlew compileNamedArguments -Pkore.namedArgumentsFix=build/e3.tsv --rerun-tasks --no-build-cache
python3 scripts/named_arguments.py build/e3.tsv
./gradlew spotlessApply
./gradlew build spotlessCheck
```

`compileNamedArguments` reúne las tareas de compilación Kotlin de cada módulo. Se fuerza su ejecución porque
restaurar clases de la caché no vuelve a generar el informe. La propiedad se resuelve desde la raíz y pasa al
compilador como `-P plugin:com.keltam.kore.named-arguments:fixOutput=<ruta>`. En este modo E3 registra las
inserciones sin emitir errores. Los demás errores de compilación siguen activos. Si falla, descarta el informe
y vuelve a generarlo.

Cada fila del TSV contiene ruta, offset UTF-16 y texto que insertar (`nombre = `). El checker elimina duplicados
entre targets. El [script](../scripts/named_arguments.py) se ejecuta por separado para que compilar nunca edite
las fuentes. Valida los offsets, rechaza nombres incompatibles en una misma posición y aplica los cambios de
atrás hacia adelante por archivo. Solo se usa una vez por informe. Spotless aplica E1 después. Revisa el diff
y corrige cualquier aviso pendiente antes de dar por terminada la migración.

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
- **El compilador** comprueba E3 en los módulos indicados [arriba](#migrar-argumentos-con-e3).
- **Revisión manual** para los nombres calificados de E4, E9, E11 y E14 a E16. En E10 el compilador exige la
  API explícita en los módulos KMP publicados. Revisa el resto a mano. En E6 revisa también las
  anotaciones sin argumentos que ktlint permite dejar junto a la declaración. En E8 el formateador conserva el
  último `if` con `else` de una lambda porque puede devolver un valor.
