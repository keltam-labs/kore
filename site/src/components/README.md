# Tutorial components

The tutorial uses these components with the project for each step.

| Component | Usage |
|---|---|
| `Checkpoint` | Shows results the reader can check. Accepts Markdown content, an optional `title` and a `command` the reader can copy. |
| `Quiz` | Takes `question`, `options`, a zero-based `answer` index and an optional `explanation`. |
| `Terminal` | Takes one or more `commands` the reader can copy. The `title`, `prompt` and `output` props are optional. Use output from a verified run. |
| `StepProgress` | Shows progress in `full` or `compact` mode. Finds the step from the path or `step` and stores completed steps in `localStorage` by number under `kore-tutorial-v2`. The `demo` option keeps the sample state in memory. |
| `NextStep` | Finds the step from the path or `step` and links to the next step in the index. If that page is missing, the link opens the index. Use `text` to customize the summary. |
| `TutorialCode` | Takes `step` and `file`. Use `mark`, `ins` or `del` to highlight lines and `collapse` to fold ranges. |
| `TutorialDiff` | Compares `file` in `step` with the previous step or `from`. The `context` prop sets how many lines to keep around each change and folds the rest. |
| `MviTimeline` | Reads the JVM recording for `step`. The `ids` prop selects events in the given order. Shows the source, intent, action, state, effects and substates. With focus on the buttons, use ←, →, Home or End. The selector uses its native keys. Missing data or events fail the build. |
| `StepFiles` | Lists the files for `step` and their changes since the previous step. |

The code components read `.kt`, `.kts`, `.toml`, `.properties` and `.md` files under `site/tutorial/<step>/`.
Use project-relative paths for `file`, such as `app/src/main/kotlin/Main.kt`. The build fails if a requested
step or file is missing. For `mark`, `ins` and `del`, use a number like `7` for a line, a string in braces
like `"{3-5,9}"` for ranges, or a string like `"7"` or a regular expression for text. You can combine these
values in an array.

## Diagnostics

`<DiagnosticsExplorer />` filters by message, group and severity. It reads `src/data/diagnostics.json`.
Direct links use catalog anchors.

Edit the tables in [processor.md](../../../doc/processor.md) and [processor.es.md](../../../doc/processor.es.md)
together. Keep the English compiler message in both tables. Translate the fix and, for warnings, the context.
Each message ends with a comment such as `<!-- kore-d0166 kore-e7c78b507995 -->`. Preserve the ID and legacy
anchor in both tables when editing or moving a row. For a new diagnostic, use only an unused ID in both
tables. Run `npm run diagnostics` from `site/` after editing either document.

The explorer shows KSP messages in English in both languages. Search also accepts older Spanish messages
from `src/data/diagnostics.legacy-es.json`, keyed by stable ID.

Test the explorer at `/kore/reference/errors/` and `/kore/es/reference/errors/`.
