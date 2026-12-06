# Plan del sitio de documentación de Kore

Una guía interactiva en español en <https://gucodero.github.io/kore/>. El lector construye una app de tareas con
Compose Desktop, consulta el código de cada paso y recorre las transiciones MVI que ejecutaron sus pruebas.
La base es Kore 0.3.0 y el modelo editorial y técnico es el sitio de netman.

## Estado

| Fase | Estado |
|---|---|
| 1. Esqueleto y Pages | Hecha (PR pendiente) |
| 2. Guías y referencia | Hecha (PR pendiente) |
| 3. Tutorial verificable y línea de tiempo | Hecha (PR pendiente) |
| 4. Pipeline, diagnósticos y publicación | Hecha (PR pendiente) |

La fase 1 deja la portada, el índice con los 13 pasos marcados como próximos y una muestra local en borrador.
El tema toma el azul marino y el coral del isotipo y usa sus variantes clara y oscura. El workflow de Pages
construye en cada PR sin filtro de rutas y despliega desde `main`, por push o ejecución manual, cuando
`KORE_PAGES` vale `true`. El lockfile `site/package-lock.json` está versionado y `npm run build` pasa con
el validador de enlaces y anclas. Quedan pendientes la revisión local de la página de muestra y la
verificación del proyecto `00-muestra` con Gradle.

## Decisiones y por qué

| Decisión | Por qué |
|---|---|
| Astro, Starlight, MDX y Expressive Code en `site/` | Conservan la navegación y la forma de explicar de netman. |
| Tema claro y oscuro con paleta propia y un SVG sencillo de Kore | Da continuidad al isotipo del repo. |
| Una app de tareas que crece en 13 pasos JVM | Permite explicar cada cambio sobre el mismo proyecto. |
| Pruebas y registros contra Kore del checkout | Un PR del procesador o del runtime puede romper un ejemplo publicado. |
| Una invocación Gradle para todo el tutorial | Comparte configuración, compilación de Kore y caché entre pasos. |
| Grabador en los tests del tutorial | El formato sirve a la web y puede evolucionar junto con sus ejemplos. |
| Diagnósticos derivados de `doc/procesador.md` | La referencia parte del catálogo que ya mantiene el repo. |

### Forma del sitio

- Seguir el orden de netman: portada con arranque rápido y un ejemplo MVI, «Qué vas a construir», tutorial, guías y
  referencia. Las páginas combinan explicación, código real, punto de control y navegación al siguiente paso.
- Configurar `site: https://gucodero.github.io`, `base: /kore`, español en la raíz y barra final. Mantener el sidebar
  de Starlight y una lista única de pasos para navegación, progreso y verificación.
- Usar `ec.config.mjs` para numeración, diferencias plegables y resaltado Kotlin. Adaptar `theme.css`, el SVG,
  los estilos de foco y los modos claro y oscuro al sitio de Kore. Mantener la interacción en scripts de Astro.
- Mantener `site/README.md`, el README de componentes y una página de muestra en borrador para revisión local.
  Validar rutas y anclas en el build, incluidos enlaces bajo `/kore/`. Usar un lockfile y `npm ci` en CI.

### Qué queda en el repo

El [README](../README.md) conserva instalación, compatibilidad, comandos y enlace al sitio. La
[guía](guia.md) se queda completa como recorrido compacto junto a [la demo Desktop](../samples/desktop/README.md).
Al publicar, añadirle un enlace al tutorial ampliado. Las reglas de generación y diagnóstico viven en
[El procesador](procesador.md) y el contrato de pruebas en [Testear un ViewModel](testear.md).

| Sección | Contenido |
|---|---|
| Guías de presentación | MVI, ViewModel y acciones, Compose, substates, carga, errores y señales. |
| Guía de pruebas | `runKoreTest`, despacho, estado y efectos, reloj virtual y errores no atrapados. |
| Guías de arquitectura | Capas, Ktorfit, multimódulo, plugin y migración desde `@KoreModule`. |
| Referencia de API | Anotaciones, artefactos, versiones compatibles y límites por plataforma. |
| Referencia de build | Plugin, opciones de KSP, archivos generados y diagnósticos del procesador. |

La guía de migración explica por separado cómo reemplazar las entradas de las features y cómo pasar de
`AppKore().koinModules` a `koreModules`. La referencia del plugin cubre `app()`, `compose()`, `testing()`,
`ktorfit()`, `packageName` y `exclude(…)`, y explica qué argumentos KSP resultan de cada opción.
Las versiones publicadas y los requisitos de GitHub Packages se documentan según el README y el CHANGELOG.

### Proyectos del tutorial y CI

Cada `site/tutorial/<NN-slug>/` tiene `settings.gradle.kts`, módulos con sus builds, código, pruebas e instrucciones
para ejecutar `run` y `test` desde el checkout con el wrapper de Kore. Usar un subproyecto `app` desde el inicio
deja el mismo punto de entrada al dividir la app. Los proyectos comparten el catálogo de versiones del repo.

- **Por paso.** Los settings incluyen la raíz de Kore como build compuesto con sustitución explícita de los cinco
  artefactos (`kore`, `kore-compose`, `kore-compiler`, `kore-test`, `kore-ktorfit`). El plugin se resuelve con
  `pluginManagement.includeBuild` hacia `kore-gradle-plugin`, igual que en la raíz. Probar que Gradle reutiliza
  ese build incluido al entrar por ambas rutas.
- **En CI.** Incluir los módulos de los pasos como subproyectos de la raíz de Kore mediante una propiedad optativa
  de settings. Reusar la sustitución de la raíz y los mismos archivos de build y fuentes. Referir las dependencias
  internas del último paso dentro de su grupo de proyectos para que resuelvan en ambos modos. Registrar las tareas
  `test` JVM de todos los módulos correspondientes en una tarea agregada con resultados por paso.
- **En la web.** Mostrar la instalación publicada con id, versión y repositorios de GitHub Packages según el
  README. Etiquetar esa configuración y explicar cómo ejecutar los proyectos del checkout. Comprobar por separado
  la resolución publicada cuando esté disponible. La verificación de PR usa el código del commit y no requiere
  credenciales de GitHub Packages.
- **Alcance.** Compilar Kotlin y KSP y correr tests JVM sin abrir ventanas. Usar `-Pkore.ios=false`, el JDK y
  Android SDK del CI de Kore para configurar la raíz, cachés de dependencias y tareas Gradle, y paralelismo entre
  proyectos. Los tests que cambian los dispatchers globales corren en serie dentro de cada proceso. El CI general
  de Kore mantiene su propia matriz.
- **Estimación inicial en Linux.** Presupuestar 3–6 min con caché y 8–15 min en frío para Gradle, incluyendo KSP,
  compilación de Kore y pruebas. Medir tiempos con y sin caché en el piloto y con los 13 pasos. Registrar
  configuración, descarga y ejecución por separado. Si supera el presupuesto, revisar las tareas que arrastra
  el agregado y el paralelismo antes de ampliar el tutorial.

### Los 13 pasos

| Paso | Cambio en la app | Qué verifica el test |
|---|---|---|
| `01-instalacion` | JDK, Compose Desktop, KSP y plugin. Init mínimo. | Estado inicial y despacho. |
| `02-viewmodel` | Explicar `KoreViewModel`, `@KoreModel` y el primer `@Action`. | Init carga las tareas de ejemplo. |
| `03-estado-intents` | Editar el borrador y agregar tareas con intents. | Cambian el borrador y la lista. |
| `04-efectos` | Añadir un efecto para devolver el foco al campo de entrada. | El efecto llega una vez y en orden. |
| `05-compose` | Conectar `Stateful`, `OnInit`, estado, gestos y `OnUiEffect`. | El contrato que consume la pantalla. |
| `06-substates` | Confirmar en diálogo, editar en bottom sheet y avisar con snackbar. | Abrir, reemplazar y cerrar. |
| `07-carga-errores` | Recargar con carga global, error y reintento. | Carga activa, fallo y recuperación. |
| `08-senales` | Una pantalla avisa a otra con `AppSignal` para recargar. | Recepción y despacho de recarga. |
| `09-tests` | `kore-test`, fakes, efectos y temporizadores. | Cierre de snackbar en tiempo virtual. |
| `10-capas` | Extraer `@UseCase`, `@Repository`, `@RemoteDS` y `@LocalDS`. | Inyectar dobles de prueba. |
| `11-inyeccion` | Usar `@Single`, `@Factory` y `@Named`. | Resolución del qualifier y ciclo de vida. |
| `12-ktorfit` | Habilitar `ktorfit()`, declarar `@Api` y `@KtorfitInstance`. | HTTP simulado y respuesta de error. |
| `13-multimodulo` | Separar app, features y red. Cargar `koreModules` con `app()`. | Koin resuelve todas las capas. |

El paso 01 incluye el mínimo necesario para grabar una inicialización. El paso 02 abre ese ejemplo y explica su
despacho. Usar `app()` desde la primera app Compose Desktop, como hace la demo, y en el paso 13 explicar el
descubrimiento: la app importa las features y la red llega por una dependencia indirecta con `implementation`.
En el paso 12, el servidor de mentira es un `MockEngine` de Ktor que responde en memoria, como en la demo.
Las pruebas controlan las respuestas y demoras para observar carga, error y reintento sin abrir un puerto.

### Grabación de «Pruébalo»

El grabador será un helper JVM en las fuentes de test compartidas de `site/tutorial/`. Usará
[`kore-test`](../kore-test) para controlar corutinas, esperar y colectar efectos. Mantenerlo privado al sitio deja
que el esquema y la instrumentación didáctica cambien juntos. Considerar una API pública por separado si aparece
un uso general de observación en otros tests de Kore.

1. Cada test narrativo ejecuta el escenario, comprueba sus resultados y exporta entradas con ids estables. Construye
   los ViewModels dentro de `runKoreTest` y se conecta con `bindKoreIntents` al despacho generado, desde el test
   del mismo módulo y con el opt-in correspondiente. Usa un solo colector de efectos por ViewModel.
2. El helper envuelve la llamada real al dispatcher y asocia el intent con la función de su rama generada. Una
   tabla explícita por ViewModel se comprueba contra las ramas de KSP en la verificación, incluidos los intents
   que comparten acción. Un fallo de despacho se registra como tal. Los eventos de inicialización o de señal
   enlazan por id a los intents que disparan, incluso si el receptor es otro ViewModel. Un evento sin despacho
   lleva acción nula y muestra el callback que lo atendió.
3. Capturar estado inicial y estado posterior por ViewModel, efectos nuevos en orden y substates por slot.
   Registrar apertura, reemplazo y cierre en puntos de observación explícitos. Para carga transitoria o un
   vencimiento, controlar una suspensión con el fake o avanzar el reloj virtual y observar antes y después.
   Usar `awaitIdle` para intents y `awaitCondition` para la recepción de señales cuando corresponda.
4. Proyectar intents, estados, efectos y substates a JSON tipado de forma explícita. Conservar el orden de los arrays,
   ordenar las claves de objetos, usar fixtures con ids fijos, reloj virtual y UTF-8 con salto final. Excluir
   rutas absolutas, trazas y tiempos reales. El esquema versionado guarda paso, escenarios, ids de eventos, origen,
   ViewModel, intent y acción, snapshots, efectos y cambios de substates. Calcular el diff de estado entre snapshots
   del mismo ViewModel, con altas, bajas y cambios de valor.
5. `npm run record` ejecuta el agregado y escribe `site/src/data/recordings/<paso>.json` tras pasar los tests.
   `npm run verify` usa esa misma ejecución para crear salidas aisladas y compararlas con lo versionado, sin
   sobrescribirlo. Ambos aceptan un paso para iterar. Declarar salidas e inputs en Gradle para que una tarea en
   caché restaure registros válidos. Fallar ante ausencias, sobrantes, ids repetidos y diferencias, indicando
   paso y escenario. Comprobar reproducibilidad en dos ejecuciones del piloto.

`<MviTimeline step="…" ids={…}>` muestra todos los eventos por defecto o la secuencia indicada. Permite seleccionar,
avanzar, retroceder, reproducir y pausar. Expone el estado nuevo y su diff, el orden de los efectos y los substates.
La reproducción usa datos estáticos y empieza por acción del lector. Añadir teclado, foco visible, etiquetas,
respeto por movimiento reducido y una primera vista legible sin JavaScript. El build valida esquema, paso e ids.

### Código real, pipeline y diagnósticos

- `TutorialCode` lee archivos Kotlin y Gradle y permite resaltar líneas. `TutorialDiff` compara contra el paso
  previo y pliega contexto. `StepFiles` señala añadidos, cambios, eliminaciones y archivos generados por KSP.
- Exportar una selección declarada de fuentes reales de `build/generated/ksp/` con su ruta y módulo a
  `site/src/data/generated/<paso>/`. Versionar esas muestras para que Astro pueda construir sin Gradle.
  El mismo flujo de `record` y `verify` las regenera o compara. Usar la ejecución agregada como fuente canónica
  porque el id de módulo del plugin depende de su ruta Gradle. Fallar si falta un archivo declarado.
- `Checkpoint` muestra resultados comprobables, `Quiz` explica la respuesta y `Terminal` usa comandos copiables
  y salidas reales. `StepProgress` guarda pasos completados en el navegador y `NextStep` usa el mismo índice.
- El pipeline propio de Kore enlaza una anotación real con su lectura por KSP, el despacho y registro generados y
  la resolución en Koin. Usar una acción del paso 02 y, para descubrimiento de módulos, una pista y
  `KoreModules.kt` del paso 13. Cada etapa muestra su fuente y distingue compilación de ejecución.
- `tools/diagnostics.mjs` extrae las tablas de [El procesador](procesador.md) y genera
  `src/data/diagnostics.json` con mensaje, corrección, grupo, severidad y ancla editorial. Buscar por mensaje y
  filtrar por grupo y severidad. Versionar y comprobar el JSON en CI con `npm run diagnostics -- --check`.
  Validar unicidad y enlaces, y admitir en el validador solo anclas dinámicas presentes en el catálogo.
- Conservar los mensajes actuales con prefijo `[Kore]`. Las anclas del sitio identifican páginas y filas.
  Considerar códigos públicos del compilador en una versión posterior si hacen falta para automatizar o referir
  errores con estabilidad. En ese caso, definir primero el catálogo en el procesador y probar su correspondencia
  con la documentación.

## Fases

Cada fase puede entrar en un PR a `main` con sus comprobaciones. La publicación se habilita al cerrar la fase 4.

1. **Esqueleto y Pages.** Crear `site/` con portada, tema, menú y componentes genéricos, y preparar
   `.github/workflows/pages.yml` como el de netman. Usar Node 24 en CI. Verificar cada PR, construir con
   `npm run build` y subir `site/dist` como artefacto para Pages. El despliegue depende de build y verificación y
   se ejecuta en `main`, por push o ejecución manual. Dar permisos de Pages y OIDC solo al job de despliegue,
   que usa el entorno `github-pages`. Cancelar verificaciones viejas de PR y serializar despliegues.
   La fase termina cuando el build comprueba enlaces y anclas y la muestra se puede recorrer localmente.
2. **Guías y referencia.** Escribir el contenido según el índice anterior. Revisar ejemplos, nombres de opciones,
   límites y migración contra el código y docs de Kore. Enlazar el catálogo de diagnósticos cuando esté listo.
3. **Tutorial verificable y línea de tiempo.** Hecha (PR pendiente). El piloto implementó 01, 02, 12 y 13 con MDX, tests
   JVM, grabador, `record`, `verify` y `MviTimeline`. Los proyectos independientes usan un build compuesto
   y los mismos módulos también se incluyen bajo `:tutorial:<paso>` en la raíz con `-Pkore.tutorial=true`.
   El agregado `tutorialTest` reutiliza la sustitución de dependencias de Kore y es la fuente canónica de
   grabaciones y muestras. Gradle usa rutas distintas en los proyectos independientes y KSP incorpora esas rutas
   a los ids de módulo. Pages verifica antes de construir el sitio. La ejecución directa de Kotlin, KSP y
   JUnit produjo las mismas grabaciones en dos corridas. Queda confirmar el wrapper en los proyectos independientes.
   Los 13 pasos tienen proyecto, página y entrada en el manifiesto del grabador. Los pasos 03 a 11 pasan del
   borrador y el foco a Compose, substates, recarga y señales, y después extraen las capas y sus registros de Koin.
   El 09 añade una prueba del vencimiento del snackbar en el límite de tres segundos virtuales. El 11 deja la
   pantalla y los ViewModels con el mismo código que el 12, que cambia la fuente remota a Ktorfit.
   Se compilaron los 13 MDX con Satteri y se cotejaron 60 pares intent/acción de los pasos nuevos contra sus
   tests narrativos. `npm run record` ejecutó Gradle y exportó las grabaciones y las muestras KSP de los pasos nuevos.
   Queda verificar el sitio completo con las nuevas grabaciones y medir los tiempos de CI con y sin caché.
4. **Pulido y publicación.** Hecha (PR pendiente). La portada y la guía de conceptos muestran el pipeline de
   anotaciones y descubrimiento multimódulo. La referencia consulta el catálogo generado, que el job de build
   comprueba antes de construir. Queda revisar en el build la navegación, búsqueda, anclas, teclado, contraste,
   modo móvil, movimiento reducido y 404.

   Para publicar, Pablo elige **GitHub Actions** como fuente en *Settings → Pages → Build and deployment* y crea
   la variable de repositorio `KORE_PAGES` con valor `true` en *Settings → Secrets and variables → Actions →
   Variables*. Tras integrar el PR en `main`, el workflow despliega en el push o mediante *Run workflow*.
   En la URL pública, comprobar la portada, la búsqueda y un paso completo del tutorial.

## Pendiente de decidir

- Confirmar la paleta y la variante del isotipo de Kore al ver la primera portada en ambos temas.
- Fijar el presupuesto de CI para el tutorial con los tiempos medidos del piloto y de los 13 pasos.
- Confirmar si la primera publicación coincide con una versión de Kore o sale por su cuenta tras verificar la
  instalación publicada. Pablo habilita Pages cuando el sitio esté listo.
