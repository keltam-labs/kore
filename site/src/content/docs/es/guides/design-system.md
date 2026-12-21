---
title: El sistema de diseño
description: Integra el tema y los componentes de marca con las capas de Kore.
---

Define el tema y los componentes compartidos en `:core:design`. Si eliges otra ruta, incluye el proyecto
en `settings.gradle.kts`, aplica el complemento de Kore y declara `kore { design() }` en el módulo.

Kore detecta cada módulo `design` cuando Gradle evalúa el proyecto. Si usas la configuración bajo demanda
y Gradle puede omitirlo, indica la ruta en el archivo `gradle.properties` de la raíz, por ejemplo
`kore.designModules=:marca:tema`. Separa las rutas con comas. Kore asigna la capa `design` a cada módulo
de la lista, salvo que su script de compilación declare otra capa.

Los módulos `ui`, `app` y `navigation` pueden depender de `design`. A su vez, un módulo `design` puede
depender de `core`, de otros módulos `design` y de proyectos sin capa reconocida, como un BOM.
Los módulos `domain`, `data`, `fixture` y `core` no pueden depender de `design`.

- **Tema.** Define en `design` los colores, la tipografía, las formas y la opacidad.
  Declara un composable `<Prefijo>Theme(dark = …) { }` y un objeto con el mismo nombre que exponga
  `.colors`, `.typography`, `.shapes` e `.isDark`. El composable traduce los roles a
  `ColorScheme`, `Typography` y `Shapes` de Material para que sus componentes hereden la marca.
  Marca el composable con `@KoreTheme` de `com.keltam.kore`. La CLI exige que el tema esté en un
  módulo `design` para evitar dependencias circulares entre la app y las pantallas.
  Declara una sola función con `@KoreTheme` en el proyecto para que la CLI pueda elegirla. KSP admite
  como máximo una por módulo. Usa una función pública de primer nivel, sin sobrecargas en el paquete.
  Omite el receptor y los parámetros de tipo y de contexto. El último parámetro debe ser
  `content: @Composable () -> Unit`. Asigna valores predeterminados a todos los demás.
  Las pantallas consultan los roles en el objeto del tema.
  `kore new screen` aplica el tema en la vista previa de cada pantalla que genera. Si el tema está en otro
  módulo, el comando agrega la dependencia en `commonMain` del módulo `ui`.
  `kore init` siempre genera la raíz de la app con `MaterialTheme`. Para usar tu tema, agrega
  la dependencia al módulo de diseño en `commonMain` de `:apps:main`, importa tu composable
  en `App.kt` y reemplaza a mano el `MaterialTheme` que envuelve a `KoreNavHost`.
- **Colores.** Nombra cada color según su función. Usa `background` y `surface` para los fondos,
  `textPrimary` y `textSecondary` para el texto, y `outline` y `divider` para los bordes. Usa `brand` en
  rellenos, `accent` en texto, iconos y controles, y `accentContainer` como su fondo suave.
  Para cada estado (`success`, `warning`, `danger`, `info`), define `<estado>` para el relleno,
  `<estado>Text` para el texto de estado con contraste mínimo de 4.5:1, `<estado>Container` para su
  fondo suave y `on<Estado>` para contenido sobre el relleno. Usa el rol `on…` correspondiente
  para todo contenido sobre un relleno.
- **Tipografía, formas y transparencias.** Da nombre a los roles de Material y a los del producto.
  Ajusta el grosor de la fuente según el rol y define un radio de esquina para cada tipo de elemento.
  Usa nombres para los valores de opacidad, como `Alpha.Disabled` y `Alpha.Hover`.
- **Componentes.** Agrupa los colores de todos los estados en una `data class <Componente>Colors`
  con `@Immutable`. Declara `object <Componente>Defaults` con `fun colors(…): <Componente>Colors`
  que lea del tema. El parámetro `colors` del componente usa esa función como valor por defecto.
  Define las variantes con parámetros como `style`, `tone` o `selected`.
- **Excepciones.** Un mapa, un código de barras, un dibujo, un color elegido por el usuario o el estilo
  monoespaciado de un ticket pueden tener valores propios. Dale un nombre al elemento y anota el ámbito
  más pequeño con `@OutsideTheme(reason = "…")` para explicar por qué queda fuera del tema.

En este ejemplo abreviado, `DemoTokens` agrupa los roles de la marca y `demoTokens(dark = dark)` elige la
paleta clara u oscura. El ejemplo muestra cómo se conectan esos roles a Material.

```kotlin
private val LocalDemoTokens = staticCompositionLocalOf<DemoTokens> {
    error(message = "Falta DemoTheme en la raíz")
}

object DemoTheme {
    val colors @Composable get() = LocalDemoTokens.current.colors
    val typography @Composable get() = LocalDemoTokens.current.typography
    val shapes @Composable get() = LocalDemoTokens.current.shapes
    val isDark @Composable get() = LocalDemoTokens.current.isDark
}

@KoreTheme
@Composable
fun DemoTheme(
    dark: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val tokens = demoTokens(dark = dark)
    val colors = tokens.colors
    val scheme = (if (dark) darkColorScheme() else lightColorScheme()).copy(
        primary = colors.brand,
        onPrimary = colors.onBrand,
        background = colors.background,
        onBackground = colors.textPrimary,
    )
    CompositionLocalProvider(value = LocalDemoTokens provides tokens) {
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
data class NoticeColors(
    val text: Color,
    val container: Color,
)

object NoticeDefaults {
    @Composable
    fun colors(tone: NoticeTone): NoticeColors = with(receiver = DemoTheme.colors) {
        when (tone) {
            NoticeTone.Info -> NoticeColors(
                text = infoText,
                container = infoContainer,
            )
            NoticeTone.Warning -> NoticeColors(
                text = warningText,
                container = warningContainer,
            )
        }
    }
}

@Composable
fun Notice(
    message: String,
    tone: NoticeTone = NoticeTone.Info,
    colors: NoticeColors = NoticeDefaults.colors(tone = tone),
) {
    Surface(color = colors.container) {
        Text(
            text = message,
            color = colors.text,
            style = DemoTheme.typography.bodyMedium,
        )
    }
}

@OutsideTheme(reason = "El lector de códigos requiere módulos negros con fondo blanco.")
private val barcodeInk = Color.Black
```

## Qué comprueba Kore

Cuando el proyecto incluye un módulo `design`, Kore revisa los archivos que procesa KSP. En proyectos
multiplataforma solo revisa `commonMain`. Omite los conjuntos de fuentes de cada plataforma, como
`androidMain` y `desktopMain`. En `ui` y `app`, cada diagnóstico indica el archivo y la línea donde
conviene reemplazar un valor fijo o una referencia directa a Material por un rol del tema.

| Si Kore encuentra… | Usa… |
|---|---|
| `MaterialTheme.colorScheme`, `typography` o `shapes`, incluso con alias, paréntesis alrededor del receptor o dentro de `with(receiver = MaterialTheme) { … }` | El rol equivalente de `<Prefijo>Theme`. |
| `Color(0x…)`, `Color(r, g, b…)` con canales numéricos o colores de Compose como `Color.White` | Un rol de `<Prefijo>Theme.colors`. Se admiten `Color.Transparent` y `Color.Unspecified`. |
| `isSystemInDarkTheme()` | `<Prefijo>Theme.isDark`. |
| Argumentos `fontSize`, `lineHeight`, `fontFamily` o `letterSpacing`, en llamadas de Compose identificables como `Text`, `BasicText`, `TextStyle`, `SpanStyle`, `ParagraphStyle` o `copy` de un estilo o rol tipográfico | Un rol de `<Prefijo>Theme.typography`. |
| `RoundedCornerShape` o `CutCornerShape` con medidas ajenas al tema | Una forma de `<Prefijo>Theme.shapes`. Se admiten `CircleShape` y las formas construidas solo con valores de `<Prefijo>Theme.shapes`. |
| `copy(alpha = …)` con un número literal sobre un `Color` o un rol de color del tema | Una transparencia con nombre en `Alpha`. |

Kore omite comentarios, el texto de las cadenas, fuentes generadas, funciones de vista previa y clases
que implementan `PreviewParameterProvider` de forma directa o por herencia. Inspecciona el código
dentro de las interpolaciones `${…}`. Usa los símbolos de KSP para identificar las anotaciones y
expandir los alias de tipo. La anotación de Kore `@OutsideTheme` se admite en clases, funciones y
propiedades. `@file:OutsideTheme(reason = "motivo")` cubre un archivo. El motivo debe contener texto.

KSP no siempre indica a qué declaración corresponde una expresión. Kore usa las importaciones, los
ámbitos y los receptores visibles para identificarla. Si detecta una posible infracción y persiste la
ambigüedad, emite un aviso incluso en modo `Strict`. El análisis no cubre todos los receptores implícitos
ni todos los casos en que Kotlin infiere los tipos.

Agregar o quitar una declaración puede cambiar cómo se interpreta un nombre en otro archivo. Por eso,
cuando estas comprobaciones están activas, Kore desactiva el procesamiento incremental de KSP en las
capas que revisa. Así puede analizar todos los archivos de la compilación.

En `design`, si el módulo declara un `@Composable` público llamado `<X>`, la
`data class <X>Colors` requiere `@Immutable` y un `object <X>Defaults` con una `fun colors(…)`
que devuelva ese tipo. Solo `<X>` puede recibir esos colores entre los composables públicos.
El tema puede recibir su paleta general. Por ejemplo, `DemoTheme` puede aceptar `DemoColors`
sin cumplir los requisitos de colores de un componente. Revisa visualmente el contraste, la elección
de los roles y dónde se aplica el tema.

KSP comprueba la firma de `@KoreTheme` independientemente del valor de `designCheck`.

Importa `com.keltam.kore.gradle.KoreModuleCheck` en el script de Gradle. El valor predeterminado es
`kore { designCheck = KoreModuleCheck.Strict }`. Usa `KoreModuleCheck.Warn` para recibir avisos o
`KoreModuleCheck.Off` para omitir la comprobación en ese proyecto. Si no hay un sistema de diseño,
Kore omite las reglas del tema.

Si el módulo de inicio de Android usa `androidHost(…)` y le falta KSP, `Strict` detiene la compilación,
`Warn` muestra un aviso y permite continuar, y `Off` omite la comprobación.
