---
title: The design system
description: Integrate your brand theme and components with Kore layers.
---

Put the theme and shared components in `:core:design`. If you use another path, include the project
in `settings.gradle.kts`, apply the Kore plugin and declare `kore { design() }` in the module.
Kore discovers `design` modules when Gradle evaluates their projects. With configuration on demand,
if Gradle can skip that project, specify its path in the root `gradle.properties` with
`kore.designModules=:brand:theme`. Separate multiple paths with commas. The list also declares
the `design` layer for the specified modules unless their scripts explicitly declare another layer.

The `ui`, `app` and `navigation` modules can depend on `design`. Among projects with a known layer,
`design` can depend on `core` and other `design` modules. It also accepts projects without a layer,
such as a BOM. The `domain`, `data`, `fixture` and `core` layers cannot depend on `design`.

- **Theme.** Store concrete values for colors, typography, shapes and opacity in `design`.
  Declare a `<Prefix>Theme(dark = …) { }` composable and an object of the same name that exposes
  `.colors`, `.typography`, `.shapes` and `.isDark`. The composable maps roles to Material's
  `ColorScheme`, `Typography` and `Shapes` so its components inherit the brand.
  Mark the composable with `@KoreTheme` from `com.keltam.kore`. The CLI requires the theme to live
  in a `design` module to avoid circular dependencies between the app and screens.
  Use a public top-level function with no overloads in its package, receiver, type parameters or
  context parameters. Its last parameter is `content: @Composable () -> Unit` and the others have
  default values. Screens read the object.
  `kore new screen` applies the theme in each new screen's preview. If the theme lives in another
  module, the command adds the dependency to the `ui` module's `commonMain`.
  `kore init` always generates the app root with `MaterialTheme`. To use your theme, add the design
  module dependency to `commonMain` in `:apps:main`, import your composable in `App.kt` and manually
  replace the `MaterialTheme` that wraps `KoreNavHost`.
- **Colors.** Name each color by its use. Use `background` and `surface` for backgrounds,
  `textPrimary` and `textSecondary` for text, and `outline` and `divider` for borders. Use `brand`
  for fills, `accent` for text, icons and controls, and `accentContainer` for their subtle background.
  For each status (`success`, `warning`, `danger`, `info`), define `<status>` for the fill,
  `<status>Text` for status text with a minimum contrast ratio of 4.5:1, `<status>Container` for its
  subtle background and `on<Status>` for content on the fill. Use the corresponding `on…` role
  for all content on a fill.
- **Typography, shapes and opacity.** Name Material and product roles.
  You can adjust a role's weight. Define a named radius for each type of element. Use named
  opacity values, such as `Alpha.Disabled` and `Alpha.Hover`.
- **Components.** Group the colors for all states in a `data class <Component>Colors` with
  `@Immutable`. Declare an `object <Component>Defaults` with a `fun colors(…): <Component>Colors`
  that reads from the theme. The component's `colors` parameter uses that function as its default.
  Request variants with names such as `style`, `tone` or `selected`.
- **Exceptions.** A map, barcode, drawing, user-selected color or monospaced ticket style can have
  its own values. Name the element and annotate the smallest scope with
  `@OutsideTheme(reason = "…")` to explain why it falls outside the theme.

In this abridged example, `DemoTokens` groups the brand roles and `demoTokens(dark = dark)` selects
the light or dark palette. The example shows how these roles connect to Material.

```kotlin
private val LocalDemoTokens = staticCompositionLocalOf<DemoTokens> {
    error(message = "Missing DemoTheme at the root")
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

@OutsideTheme(reason = "The barcode reader requires black modules on a white background.")
private val barcodeInk = Color.Black
```

## What Kore checks

In builds with `design`, Kore checks the sources KSP compiles. In multiplatform projects,
the check covers only `commonMain` sources. It skips UI code in target-specific source sets,
such as `androidMain` and `desktopMain`. In `ui` and `app`, the diagnostic gives the file and
line for each use that should move to the theme.

| If Kore finds… | Use… |
|---|---|
| `MaterialTheme.colorScheme`, `typography` or `shapes`, even with aliases, parentheses around the receiver or inside `with(receiver = MaterialTheme) { … }` | The equivalent role in `<Prefix>Theme`. |
| `Color(0x…)`, `Color(r, g, b…)` with numeric channels or Compose colors such as `Color.White` | A role in `<Prefix>Theme.colors`. Kore allows `Color.Transparent` and `Color.Unspecified`. |
| `isSystemInDarkTheme()` | `<Prefix>Theme.isDark`. |
| `fontSize`, `lineHeight`, `fontFamily` or `letterSpacing` arguments in identifiable Compose calls such as `Text`, `BasicText`, `TextStyle`, `SpanStyle`, `ParagraphStyle` or `copy` on a style or typography role | A role in `<Prefix>Theme.typography`. |
| `RoundedCornerShape` or `CutCornerShape` with measurements outside the theme | A shape in `<Prefix>Theme.shapes`. Kore allows `CircleShape` and shapes built entirely from `<Prefix>Theme.shapes` values. |
| `copy(alpha = …)` with a numeric literal on a `Color` or theme color role | A named opacity in `Alpha`. |

Kore skips comments, string text, generated sources, preview functions and classes that implement
`PreviewParameterProvider`, even through a supertype. It inspects code inside `${…}` interpolations.
It uses KSP symbols to identify annotations and expand type aliases. Kore allows its `@OutsideTheme`
annotation on classes, functions and properties. `@file:OutsideTheme(reason = "reason")` covers a file.
The reason must contain text.

KSP doesn't expose the resolution of every expression. Kore uses imports, scopes and visible
receivers to identify uses. If a use matches a rule but its identity remains ambiguous, Kore
issues a warning even in `Strict` mode. The analysis doesn't cover all implicit receivers or
Kotlin type inference. When checks are active in these layers, Kore disables incremental KSP
processing so the detector sees all sources in the compilation. Adding or removing a declaration
can change how a name resolves in another file.

In `design`, if the module declares a public `@Composable` named `<X>`, the
`data class <X>Colors` requires `@Immutable` and an `object <X>Defaults` with a `fun colors(…)`
that returns that type. Among public composables, only `<X>` can receive those colors.
The theme can receive its general palette. For example, `DemoTheme` can accept `DemoColors`
without the component color requirements. Review role selection, contrast and where the theme
applies visually.

Validation of the `@KoreTheme` signature is structural and independent of `designCheck`.

The default setting is `kore { designCheck = KoreModuleCheck.Strict }`.
`KoreModuleCheck.Warn` reports warnings and `KoreModuleCheck.Off` skips this validation in the
project. Import `com.keltam.kore.gradle.KoreModuleCheck` in the Gradle script. Builds without
a design system disable theme rules. If an Android launcher configured with `androidHost(…)`
lacks KSP, `Strict` fails, `Warn` issues a warning and continues, and `Off` skips the check.
