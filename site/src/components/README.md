# Componentes del tutorial

La página [muestra.mdx](../content/docs/muestra.mdx) usa los componentes con el proyecto del paso 02.

| Componente | Uso |
|---|---|
| `Checkpoint` | Muestra resultados que el lector puede comprobar. Recibe contenido Markdown, un `title` opcional y un `command` copiable. |
| `Quiz` | Recibe `question`, `options`, el índice `answer` desde cero y una `explanation` opcional. |
| `Terminal` | Recibe uno o varios `commands` copiables, con `title`, `prompt` y `output` opcionales. Si incluyes la salida, usa la de una ejecución comprobada. |
| `StepProgress` | Muestra los avances en modo `full` o `compact`. Detecta el paso por la ruta o por `step` y guarda los pasos completados en `localStorage` con la clave `kore-tutorial`. La opción `demo` mantiene el estado de la muestra en memoria. |
| `NextStep` | Detecta el paso por la ruta o por `step` y enlaza el siguiente paso del índice. Si falta su página, lleva al índice. `text` permite ajustar el resumen. |
| `TutorialCode` | Recibe `step` y `file`. Permite marcar líneas con `mark`, `ins` o `del` y plegar rangos con `collapse`. |
| `TutorialDiff` | Compara `file` en `step` con el paso anterior o con `from`. `context` conserva un número de líneas alrededor de cada cambio y pliega el resto. |
| `MviTimeline` | Lee la grabación JVM de `step`. `ids` selecciona eventos en el orden indicado. Muestra origen, intent, acción, estado, efectos y substates. Con foco en los botones, usa ←, →, Inicio o Fin. El selector tiene sus teclas nativas. El build falla si faltan datos o eventos. |
| `StepFiles` | Lista los archivos de `step`, sus cambios respecto del paso anterior y cuáles genera KSP. `hideGenerated` oculta los generados. |

Los componentes de código leen `.kt`, `.kts`, `.toml`, `.properties` y `.md` en `site/tutorial/<paso>/`. Las rutas
de `file` son relativas al proyecto, por ejemplo `app/src/main/kotlin/Main.kt`. Los pasos o archivos solicitados
que falten provocan un error de build. `TutorialCode` y `TutorialDiff` admiten `source={false}` para ocultar el
enlace al archivo en GitHub. En `mark`, `ins` y `del`, usa un número como `7` para marcar una línea,
una cadena entre llaves como `"{3-5,9}"` para rangos, y una cadena como `"7"` o una expresión regular
para marcar texto. Puedes combinar estos valores en un arreglo.

Para KSP, conserva el módulo y la ruta de Gradle al exportar las fuentes. Por ejemplo, coloca
`app/build/generated/ksp/main/kotlin/Dispatch.kt` en
`src/data/generated/<paso>/app/build/generated/ksp/main/kotlin/Dispatch.kt`. Los componentes reciben la misma
ruta `file` que en el proyecto. Astro lee las copias versionadas para mostrar la selección que verifica CI.

## Pipeline y diagnósticos

`<KorePipeline />` muestra la anotación y el despacho del paso 02, el registro generado del paso 11
y la resolución de `Stateful` en Koin. `<KorePipeline variant="multimodulo" />` recorre la pista,
`koreModules` y el arranque con `startKore()` del paso 13. Cada etapa señala si ocurre en compilación o en ejecución,
y enlaza a sus fuentes reales. Las etapas se abren con Tab y Enter o Espacio.

`<DiagnosticsExplorer />` filtra por mensaje, grupo y severidad. Lee `src/data/diagnostics.json`, que se
regenera con `npm run diagnostics` desde `site/`. Los enlaces directos usan las anclas del catálogo.
El ancla de un mensaje se conserva al reordenar filas o editar la corrección. Si cambias el texto del
mensaje, revisa también sus enlaces. Los avisos conservan la columna «Cuándo sale» del documento de origen.

Las dos variantes del pipeline y el explorador se pueden probar en `/kore/muestra/` en desarrollo.
