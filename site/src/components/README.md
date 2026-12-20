# Componentes del tutorial

El tutorial usa estos componentes con sus proyectos por paso.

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
| `StepFiles` | Lista los archivos de `step` y sus cambios respecto del paso anterior. |

Los componentes de código leen `.kt`, `.kts`, `.toml`, `.properties` y `.md` en `site/tutorial/<paso>/`. Las rutas
de `file` son relativas al proyecto, por ejemplo `app/src/main/kotlin/Main.kt`. Los pasos o archivos solicitados
que falten provocan un error de build. En `mark`, `ins` y `del`, usa un número como `7` para marcar una línea,
una cadena entre llaves como `"{3-5,9}"` para rangos, y una cadena como `"7"` o una expresión regular
para marcar texto. Puedes combinar estos valores en un arreglo.

## Diagnósticos

`<DiagnosticsExplorer />` filtra por mensaje, grupo y severidad. Lee `src/data/diagnostics.json`, que se
regenera con `npm run diagnostics` desde `site/`. Los enlaces directos usan las anclas del catálogo.
Cada mensaje de `doc/procesador.md` termina con un comentario como `<!-- kore-d0166 kore-e7c78b507995 -->`.
Conserva el id y el ancla histórica al editar o mover la fila. Para un diagnóstico nuevo usa solo
un id libre, por ejemplo `<!-- kore-d0216 -->`. En `doc/diagnostics.en.json` cada id admite un objeto
con `message` (incluido `[Kore]`), `correction` y, para avisos, `context`. El explorador usa el español
para cada campo que falte. Regenera el catálogo después de editar cualquiera de las dos fuentes.

Los mensajes de KSP se muestran en inglés en ambos idiomas. El buscador acepta también los textos
anteriores en español de `src/data/diagnostics.legacy-es.json`, asociados por id estable.

El explorador se puede probar en `/kore/referencia/errores/`.
