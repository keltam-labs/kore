---
title: El design system
description: Integra el tema y los componentes de marca con las capas de Kore.
---

Pon el tema y los componentes comunes en `:core:design`. Si usas otra ruta, incluye el proyecto en
`settings.gradle.kts`, aplica el plugin de Kore y declara `kore { design() }` en el módulo.
En el `gradle.properties` de la raíz, añade `kore.designModules=:marca:tema` con la ruta incluida.
Separa varias rutas con comas. Gradle conoce esas rutas aunque configure los proyectos bajo demanda.
Los módulos `ui`, `app` y `navigation` pueden
depender de `design`. Un módulo `design` solo depende de proyectos `core` y de otros `design`.
`domain`, `data`, `fixture` y `core` quedan fuera de esa dependencia.

- **Tema.** En `design` viven los valores concretos de color, tipografía, formas y transparencias.
  Declara un composable `<Prefijo>Theme(dark = …) { }` y un objeto con el mismo nombre que exponga
  `.colors`, `.typography`, `.shapes` e `.isDark`. El composable traduce los roles a
  `ColorScheme`, `Typography` y `Shapes` de Material para que sus componentes hereden la marca.
  Aplica el composable en la raíz de la app y en las previews. Las pantallas leen el objeto.
- **Colores.** Usa un nombre por color según su uso. Para fondos, `background` y `surface`. Para
  texto, `textPrimary` y `textSecondary`. Para bordes, `outline` y `divider`. Usa `brand` en
  rellenos, `accent` en texto, iconos y controles, y `accentContainer` como su fondo suave.
  Para cada estado (`success`, `warning`, `danger`, `info`), define `<estado>` para el relleno,
  `<estado>Text` para el texto de estado con contraste mínimo de 4.5:1, `<estado>Container` para su
  fondo suave y `on<Estado>` para contenido sobre el relleno. Usa el rol `on…` correspondiente
  para todo contenido sobre un relleno.
- **Tipografía, formas y transparencias.** Da nombre a los roles de Material y a los del producto.
  Puedes ajustar el peso de un rol. Define un radio con nombre por tipo de pieza. Usa valores con
  nombre para la transparencia, como `Alpha.Disabled` y `Alpha.Hover`.
- **Componentes.** Agrupa los colores de todos los estados en una `data class <Componente>Colors`
  con `@Immutable`. Declara `object <Componente>Defaults` con `fun colors(…): <Componente>Colors`
  que lea del tema. El parámetro `colors` del componente usa esa función como valor por defecto.
  Pide las variantes con nombres como `style`, `tone` o `selected`.
- **Excepciones.** Un mapa, un código de barras, un dibujo, un color elegido por el usuario o el estilo
  monoespaciado de un ticket pueden tener valores propios. Da nombre a la pieza y anota el alcance
  más pequeño con `@OutsideTheme(reason = "…")` para explicar por qué queda fuera del tema.

En este ejemplo abreviado, `DemoTokens` agrupa los roles de la marca y `demoTokens(dark)` elige la
paleta clara u oscura. El ejemplo muestra cómo se conectan esos roles a Material.

```kotlin
private val LocalDemoTokens = staticCompositionLocalOf<DemoTokens> {
    error("Falta DemoTheme en la raíz")
}

object DemoTheme {
    val colors @Composable get() = LocalDemoTokens.current.colors
    val typography @Composable get() = LocalDemoTokens.current.typography
    val shapes @Composable get() = LocalDemoTokens.current.shapes
    val isDark @Composable get() = LocalDemoTokens.current.isDark
}

@Composable
fun DemoTheme(dark: Boolean, content: @Composable () -> Unit) {
    val tokens = demoTokens(dark)
    val colors = tokens.colors
    val scheme = (if (dark) darkColorScheme() else lightColorScheme()).copy(
        primary = colors.brand, onPrimary = colors.onBrand,
        background = colors.background, onBackground = colors.textPrimary,
    )
    CompositionLocalProvider(LocalDemoTokens provides tokens) {
        MaterialTheme(
            colorScheme = scheme,
            typography = Typography(bodyMedium = tokens.typography.bodyMedium),
            shapes = Shapes(small = tokens.shapes.button),
            content = content,
        )
    }
}
```

```kotlin
enum class NoticeTone { Info, Warning }

@Immutable
data class NoticeColors(val text: Color, val container: Color)

object NoticeDefaults {
    @Composable
    fun colors(tone: NoticeTone): NoticeColors = with(DemoTheme.colors) {
        when (tone) {
            NoticeTone.Info -> NoticeColors(infoText, infoContainer)
            NoticeTone.Warning -> NoticeColors(warningText, warningContainer)
        }
    }
}

@Composable
fun Notice(
    message: String,
    tone: NoticeTone = NoticeTone.Info,
    colors: NoticeColors = NoticeDefaults.colors(tone),
) {
    Surface(color = colors.container) {
        Text(message, color = colors.text, style = DemoTheme.typography.bodyMedium)
    }
}

@OutsideTheme("El lector de códigos requiere módulos negros con fondo blanco.")
private val barcodeInk = Color.Black
```

## Qué comprueba Kore

En builds con `design`, Kore revisa las fuentes que compila KSP. En multiplataforma, el plugin
configura KSP en `commonMain`. Las fuentes exclusivas de los targets, como `androidMain` y
`desktopMain`, quedan fuera de esa comprobación. En `ui` y `app` el diagnóstico indica el archivo
y la línea de cada uso que deba moverse al tema.

| Si Kore encuentra… | Usa… |
|---|---|
| `MaterialTheme.colorScheme`, `typography` o `shapes`, incluso con alias, paréntesis alrededor del receptor o dentro de `with(MaterialTheme) { … }` | El rol equivalente de `<Prefijo>Theme`. |
| `Color(0x…)`, `Color(r, g, b…)` con canales numéricos o colores de Compose como `Color.White` | Un rol de `<Prefijo>Theme.colors`. Se admiten `Color.Transparent` y `Color.Unspecified`. |
| `isSystemInDarkTheme()` | `<Prefijo>Theme.isDark`. |
| Argumentos `fontSize`, `lineHeight`, `fontFamily` o `letterSpacing`, en llamadas de Compose identificables como `Text`, `BasicText`, `TextStyle`, `SpanStyle`, `ParagraphStyle` o `copy` de un estilo o rol tipográfico | Un rol de `<Prefijo>Theme.typography`. |
| `RoundedCornerShape` o `CutCornerShape` con medidas ajenas al tema | Una forma de `<Prefijo>Theme.shapes`. Se admiten `CircleShape` y las formas construidas solo con valores de `<Prefijo>Theme.shapes`. |
| `copy(alpha = …)` con un número literal sobre un `Color` o un rol de color del tema | Una transparencia con nombre en `Alpha`. |

Kore omite comentarios, el texto de las cadenas, fuentes generadas, funciones de preview y clases
que implementan `PreviewParameterProvider`, incluso a través de un supertipo. Inspecciona el código
dentro de las interpolaciones `${…}`. Usa los símbolos de KSP para identificar las anotaciones y
expandir los alias de tipo. La anotación de Kore `@OutsideTheme` se admite en clases, funciones y
propiedades. `@file:OutsideTheme("motivo")` cubre un archivo. El motivo debe contener texto.

KSP no expone la resolución de todas las expresiones. Kore usa los imports, los ámbitos y los
receptores visibles para identificar los usos. Si un uso coincide con una regla y su identidad
queda ambigua, Kore emite una advertencia incluso en `Strict`. El análisis no cubre todos los
receptores implícitos ni la inferencia de tipos de Kotlin. Con el chequeo activo en estas capas,
Kore desactiva el modo incremental de KSP para que el detector vea todas las fuentes de la
compilación. Agregar o quitar una declaración puede cambiar cómo se resuelve un nombre en otro
archivo.

En `design`, una `data class <X>Colors` requiere `@Immutable` y un `object <X>Defaults` con una
`fun colors(…)` que devuelva ese tipo. Si un `@Composable` público recibe `<X>Colors`, debe
llamarse `<X>`. La selección de roles, el contraste y el lugar donde se aplica el tema forman
parte de la revisión visual.

El ajuste `kore { designCheck = KoreModuleCheck.Strict }` es el predeterminado.
`KoreModuleCheck.Warn` informa advertencias y `KoreModuleCheck.Off` omite esta validación en el
proyecto. Importa `com.keltam.kore.gradle.KoreModuleCheck` en el script de Gradle. En builds sin
design system, las reglas de tema quedan desactivadas. Si un launcher de Android configurado
con `androidHost(…)` carece de KSP, `Strict` falla, `Warn` avisa y permite continuar, y `Off`
omite la comprobación.

