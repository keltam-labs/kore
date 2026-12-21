# Kotlin code style

[Español](style.es.md)

These rules apply to Kore and the code the CLI generates. Spotless formats code with ktlint and
`.editorconfig`. The compiler checks E3. Each section identifies any checks you need to make by hand.

## Rules

### E1 · One named argument per line for two or more arguments

Keep a single named argument on the same line as the call or annotation if it fits. If a call or
annotation has two or more arguments and at least one is named, put each argument on its own line.
Add a trailing comma so you can add another argument without changing the preceding line.

```kotlin
copy(draft = intent.text)

@Description(value = "Note text")

errorResource(
    error = "Could not load notes",
    cause = e,
)
```

If a call with one argument exceeds the line limit, split it like a call with several arguments.
If it fits, the formatter joins the lines and removes the trailing comma. When a function has a long
signature and its expression body fits on the next line, the formatter can break after `=` to keep
the call on one line.

`kore:short-expression` also joins short `if` conditions and operands. It counts indentation and the
rest of the line. It preserves comments and the content blocks in E13. Outside a composable, it can
join a trailing lambda if its only call spans multiple lines because of a named argument. If the call
is to `content` or its name starts with an uppercase letter, the formatter preserves the block even
outside `@Composable` functions.

`kore:named-argument-wrapping` counts only arguments inside the parentheses. A trailing lambda
outside them doesn’t count. See E12 for the exception for `Modifier` chains.

### E2 · One function parameter per line for two or more parameters

Keep a single function parameter on the same line. For two or more parameters, put each on its
own line and add a trailing comma.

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

ktlint applies `function-signature` with
`ktlint_function_signature_rule_force_multiline_when_parameter_count_greater_or_equal_than = 2`.

### E3 · Always use named arguments

Name each argument, even in calls with a single argument, and follow E1.

```kotlin
ScreenPreview(uiState = NotesUiState()) {
    NotesScreen()
}

ErrorNotice(message = "Could not delete the note").enable()
```

The following exceptions apply on all platforms.

- A trailing lambda sits outside the parentheses, as in `Column(…) { }`. Name lambdas inside parentheses.
- The argument belongs to a `vararg` parameter, as in `listOf("a", "b")`. Name the other arguments.
  Check which overload Kotlin selects. `listOf(element = 1)` takes an ordinary parameter,
  while `listOf(1, 2)` takes a `vararg`.
- Kotlin doesn’t allow named arguments. Examples include calls to Java methods, functions without
  stable parameter names and function values such as `onDelete(note)`.

Common source sets (`commonMain`, `commonTest` and shared intermediate source sets) have one more
exception. Both the checker and the automatic fix skip calls to `expect` or `actual` declarations,
including constructors and members of `expect` or `actual` classes. FIR uses the calling file’s
module to decide whether this exception applies. Names can vary across targets,
and an `actual typealias` can refer to Java on the JVM. For example, use `IllegalStateException("failed")`
and `append(char)` on a `StringBuilder`. If a compiled library loses the `actual` marker, the checker
recognizes the Java aliases in `platformAliases` by fully qualified name. E3 still applies in
platform source sets.

The checker covers other standard library calls (`error(message = "…")`, `require(value = …)`),
constructors, annotations (`@Description(value = "…")`), supertype arguments, `this(…)` and `super(…)`
delegation and enum entries. The FIR checker uses the parameter that K2 resolves for each argument.
Each violation fails compilation with an error like this one.

```text
[Kore] E3: name the argument: `message = …`
```

If FIR loses the marker and the name varies across platforms, suppress E3 only on that call and
explain the platform difference. This example uses `commonMain`.

```kotlin
// Navigation calls the parameter destinationId on Android and route on other targets.
@Suppress("KORE_POSITIONAL_ARGUMENT")
controller.popBackStack(
    controller.graph.id,
    inclusive = true,
)
```

With Kotlin 2.5.x, `com.keltam.kore` enables E3 by default in production and test code for JVM,
KMP and Android modules. Declaring the plugin at the root with `apply false` or in `pluginManagement`
only makes it available to modules. If AGP bundles an older Kotlin version, add
`id("org.jetbrains.kotlin.jvm") version "2.5.0" apply false` to the root `plugins` block.
AGP then uses the Kotlin 2.5 plugin without applying the JVM plugin to the app.

The checker skips sources in the module’s build directory, including KSP output.
It checks packages named `build` under `src/`. Kotlin snippets inside strings do not count as calls
in the module.

The [FIR checker](../kore-gradle-plugin/kore-named-arguments) ships as
`com.keltam.kore:kore-named-arguments`. It requires Kotlin 2.5.x. With other versions, Kore skips E3
and warns once per build. Running `koreNameArguments` with an incompatible version fails.
To silence the warning or fix one module at a time, use `kore { namedArguments = false }` in each remaining
module. The formatter stays available.

In this repository, libraries, the processor, fixtures and demo routes apply `NamedArgumentsPlugin`
directly. The rest of the demo and the tutorial modules get E3 through the Kore plugin. The convention
and tooling builds skip E3. The included plugin build hosts both style JARs as separate projects and
uses `kore.publish`. Gradle substitutes their coordinates without publishing and compiles the checker
without applying it to itself.

#### Migrate arguments with E3

Install the [development prerequisites](../README.md#development). Run each command separately from
the repository root. On macOS, leave iOS enabled to cover its sources.

```bash
./gradlew :kore-gradle-plugin:kore-named-arguments:test
./gradlew koreNameArguments
./gradlew spotlessApply
./gradlew build spotlessCheck
```

Run `koreNameArguments` directly and spell out the task name. To fix one module, use its full
task path, such as `:kore:koreNameArguments`. The task runs E3 in fix mode even if you’ve disabled
it in the DSL. It compiles production and test sources for the available targets without reusing
cached results. Each module gets a fresh report in `build/kore/named-arguments.tsv`.
Other compilation errors can still stop the task.

Each row lists a file path, an offset in UTF-16 code units and the text to insert (`name = `).
Offsets exclude the byte order mark (BOM) and count each CRLF pair as one line break.

The task checks all reports before editing any files. It accepts only `.kt` files in the selected
modules’ source sets, including shared sources, and excludes every project’s build directories.
It ignores duplicate edits and fails if two modules or targets propose different names at the same
position. It also rejects files with mixed line endings or a modification time later than the report’s.

Leave the sources untouched while the task runs. It inserts names from the end of each file backward
and preserves the BOM and LF or CRLF line endings. Review the diff, reenable E3 if you disabled it
and check that the project compiles.

### E5 · One constructor parameter per line

Put each primary constructor parameter on its own line, even if there is only one. Add a trailing comma.

```kotlin
data class UpdateFilter(
    val text: String,
) : NotesUiIntent
```

ktlint applies `class-signature` with
`ktlint_class_signature_rule_force_multiline_when_parameter_count_greater_or_equal_than = 1`.

### E6 · One annotation per line before the annotated declaration

Put each annotation on its own line, including annotations on constructor parameters.

```kotlin
data class Add(
    @Description(value = "Text to save")
    @NotBlank
    @Length(max = 500)
    val text: String,
) : NotesUiIntent
```

ktlint applies `annotation`.

### E7 · Blank line between class members

Separate classes, objects and functions inside a class or interface with a blank line.

ktlint applies `blank-line-before-declaration`.

### E8 · Always use braces for `if` statements

```kotlin
if (loadId == latestLoad) {
    isLoading = false
}
```

Omit braces for a single-line `if`–`else` expression such as `draft = if (draft == text) "" else draft`.

ktlint applies `multiline-if-else`. The custom `kore:if-statement-braces` rule handles statements.

### E9 · Avoid `when` expressions as arguments

Assign the `when` expression to a `val` before the call. Do the same when the subject of a `when`
is a call that spans multiple lines.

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

Review this rule manually.

### E10 · Explicit `public` and `: Unit` only in published KMP modules

Kore's published KMP modules use *explicit API mode*. The `kore-compiler` and `build-logic` modules
omit it. Omit `public` and `: Unit` in samples and in the code the CLI generates.

The compiler enforces this rule in published KMP modules. Review other modules manually.

### E4 · Sort imports and avoid fully qualified names in code

Sort imports lexicographically in ASCII order. Uppercase letters come before lowercase letters.
Put the `java`, `javax` and `kotlin` groups last, in that order. Sort aliased imports by package.
Import each class and use its short name in code.

ktlint applies `import-ordering`. Check for fully qualified names manually.

### E11 · Import the screen contract with aliases

Define the screen contract in `<X>Contract.kt`. It includes the types that implement `UiState`,
`UiIntent`, `UiEffect` and `UiSubstate`. The view model and screen import these types using the Kore
interface names as aliases. This keeps names consistent across screens and avoids conflicts with
Compose's `State` and Android's `Intent`. Use other aliases only to resolve name conflicts.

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

If the screen has no effects, use `import com.keltam.kore.UiEffect` without an alias. For intents, always
declare a sealed type, even if it has no variants. The `UiIntent` marker interface itself isn’t
sealed, so it can’t serve as the intent type of a `@KoreModel` view model. In the contract file,
import Kore interfaces without aliases.

Check the aliases manually or write a custom rule. Kore’s formatter checks import order only.

### E12 · One call per line in `Modifier` chains

If a chain starts with `Modifier` or the `modifier` parameter and has at least two calls, put each
call on its own line below the receiver. Wrap the argument that takes the chain as in E1, even if
it is the only argument. Keep a single call inline.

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

The `kore:modifier-chain-argument` rule splits calls on `Modifier` and `modifier` and wraps the argument
list that takes the chain. Other chains keep ktlint's default threshold.

### E13 · Give composable content its own block

Put a composable's content lambda in its own block, even for a single call like `content()`.
This includes the trailing lambda and slots such as `title` or `label`. Put each content call on
its own line without semicolons. Event lambdas (`onClick`, `onValueChange`) can stay inline if they
fit. The formatter preserves blocks that the author wrote across multiple lines.

```kotlin
TextButton(onClick = { execUiIntent(intent = UiIntent.Reload) }) {
    Text(text = "Retry")
}
```

Inside an `@Composable` function, `kore:composable-content-block` checks trailing and named
lambdas, including nested ones. It formats a lambda if every statement calls `content` or a name
that starts with an uppercase letter. Constructor calls can match this pattern too.

### E14 · Pass named arguments in declaration order

Pass arguments in the order the function declares them. Follow the Compose guidelines for composable
parameters. Start with required parameters, then `modifier: Modifier = Modifier`, optional parameters
and finally content.

Review this rule manually.

### E15 · Expression bodies only for Screen and Preview

Write the screen as `fun <X>Screen() = Stateful<<X>ViewModel> { … }` and the preview as
`fun <X>ScreenPreview() = <Theme> { … }`. Use block bodies for other composables.

Review this rule manually.

### E16 · One screen per file

Use separate files for the screen (`<X>Screen.kt`), view model (`<X>ViewModel.kt`) and contract
(`<X>Contract.kt`). Keep the screen’s private composables in `<X>Screen.kt`.

Review this rule manually.

## Configuration

Install the [development prerequisites](../README.md#development) and run these commands from the
repository root.

```bash
./gradlew :kore-gradle-plugin:kore-ktlint-rules:test   # test custom rules alone and with standard rules
./gradlew spotlessApply                    # fix the files
./gradlew spotlessCheck                    # check the result without editing files
```

The reference test formats six files in memory using the repository’s `.editorconfig`. It checks
the screen, view model and contract for both Notes and NotesHelp in the desktop sample. The formatter
must leave all six files unchanged and report no warnings.

Review the diff after formatting. Fix any remaining ktlint warnings manually, such as a long line
that ktlint cannot split. The CI `build` job checks formatting before compiling Kore.

Spotless covers `.kt` and `.kts` files in the modules, included builds and tutorial. It excludes
build directories, KSP output, generated copies for the site and the CLI and its templates.
See the [version catalog](../gradle/libs.versions.toml) and [.editorconfig](../.editorconfig).

By default, `com.keltam.kore` adds Kotlin formatting to Spotless if neither the module nor the root
project defines a Kotlin format. This applies even if Spotless handles other formats such as Java
or `misc`. Both `check` and `build` enforce formatting. To defer setup, use `kore { formatting = false }`.
This preserves your formats and leaves E3 unchanged. To enable Kore formatting, remove the option,
run `./gradlew spotlessApply` and review the changes.

The Gradle plugin JAR includes the same `.editorconfig` for consumer projects. Kore passes the
`[*.{kt,kts}]` section to ktlint for `src/**/*.kt` files. Repository-specific path exceptions stay
local. For each file, ktlint applies the matching `.editorconfig` keys on top of that baseline.
Kore keeps the standard `indent`, `string-template-indent` and `chain-method-continuation` rules disabled.

When generating calls and expression bodies, the CLI reads `max_line_length` from the root
`.editorconfig` in sections `[*]`, `[*.kt]`, `[*.{kt,kts}]` or `[*.{kts,kt}]`. The default is 120.
ktlint applies path patterns and settings from subdirectories when it runs.

If the module or root already declares a Kotlin format in Spotless, Kore keeps it without adding
another. Set `target("src/**/*.kt")` in the module or `target("**/src/**/*.kt")` at the root. Include
any custom directories too. The implicit Spotless target can include sources that Kore and KSP
generate in `build/generated` because Gradle registers them as Kotlin sources.

- **Standard ktlint rules** cover signatures in E2 and E5, import order in E4, annotations in E6,
  declaration spacing in E7 and multiline `if` expressions in E8. They also enforce trailing commas
  and the line limit (120 by default). Consecutive `when` branches can mix expressions and blocks.
- **Kore rules** fix E1, braces in E8, `Modifier` chains and their arguments in E12 and lambdas in
  E13. The `kore:chain-method-continuation` rule delegates other chains to ktlint. The `kore:indent`
  rule uses standard four-space indentation without adding a level for supertype calls. Indent the
  arguments one level below the declaration and align the closing parenthesis with the declaration.
  The rules ship as [com.keltam.kore:kore-ktlint-rules](../kore-gradle-plugin/kore-ktlint-rules).
  Gradle substitutes the local JAR for the Spotless dependency. You can work without publishing the
  JAR or installing ktlint.
- **The compiler** checks E3 in [modules that enable E3](#e3--always-use-named-arguments).
- **Manual review** covers fully qualified names in E4, E9, E11 and E14 through E16. For E10, the
  compiler enforces explicit API mode in published KMP modules. Review the rest manually. For E6,
  also check annotations without arguments that ktlint allows beside the declaration. For E8, the
  formatter preserves the last `if` with an `else` in a lambda because it can return a value.
