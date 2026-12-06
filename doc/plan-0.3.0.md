# Plan de la 0.3.0: multimódulo sin configuración

La `0.3.0` es la segunda etapa de la [hoja de ruta](hoja-de-ruta.md). Hoy cada feature declara una clase `@KoreModule` y
la app la lista en `@Kore(modules = …)`: dos pasos a mano por módulo, y si uno se olvida, el módulo de Koin
de la feature no se carga. Además, configurar KSP en un módulo multiplataforma requiere copiar varias líneas
del README.
Al terminar esta etapa, una feature no declara nada y la app solo se marca como app:

```kotlin
// feature/notes/build.gradle.kts
plugins { id("com.gucodero.kore") }

// app/build.gradle.kts
plugins { id("com.gucodero.kore") }
kore { app() }

// Main.kt
startKoin { modules(koreModules) }   // generado: la app y todas sus features
```

## Estado

| Fase | Estado |
|---|---|
| 0. La prueba de descubrimiento | Hecha: funciona en multiplataforma y en JVM (abajo) |
| 1. El descubrimiento en el procesador | Hecha (#25) |
| 2. El plugin de Gradle | Hecha (#27) |
| 3. La demo multimódulo | Hecha (#28) |
| 4. La documentación y la `v0.3.0` | Hecha (#29); publicada el 2026-12-06 |

---

## La prueba de descubrimiento

La hoja de ruta pedía confirmar antes que `Resolver.getDeclarationsFromPackage` (experimental en KSP) ve lo que otro
módulo generó en un paquete fijo. Con una rama descartable, la feature generó una clase anotada en
`com.gucodero.kore.generated` y el procesador de la app la buscó en ese paquete:

| Caso | Dónde corre KSP en la app | Resultado |
|---|---|---|
| Multiplataforma (`fixtures/app` → `fixtures/feature`) | `kspCommonMainKotlinMetadata` | La encuentra en la klib de la feature y lee el argumento de su anotación |
| JVM (`samples/desktop/app` → `samples/desktop/notes`) | `kspKotlin` | La encuentra en el jar de la feature y lee el argumento de su anotación |

El procesador solo ve el classpath de compilación: una dependencia indirecta con `implementation` no aparece. Por eso
cada módulo suma a su registro los módulos que encuentra, y la app recibe los indirectos a través de los directos.

---

## Decisiones tomadas

### La pista de cada módulo

Cada módulo Gradle con declaraciones de Kore, punto de entrada, `kore.moduleId` o `kore.app=true` genera, en
`com.gucodero.kore.generated`, un `object` público con su módulo de Koin y una anotación con lo que la app necesita
saber de él:

```kotlin
// Generado en la feature :feature:notes
@KoreModuleHint(
    id = ":feature:notes",
    provided = […], requiredBy = […], required = […],   // lo que hoy lleva el manifiesto
    includes = [":core:network"],
)
public object KoreModule__cfeature_cnotes {
    public val module: Module = module { includes(notesLocalModule, KoreModule__ccore_cnetwork.module) }
}
```

- **El nombre sale del id del módulo**, que es único en el build: la ruta del proyecto Gradle (`:feature:notes` →
  `KoreModule__cfeature_cnotes`). Lo pasa el plugin como argumento de KSP (`kore.moduleId`). Sin plugin, el id es el
  nombre calificado del `@KoreModule`, como hoy. La codificación conserva los alfanuméricos ASCII, escribe
  `_` como `__`, `:` como `_c` y cualquier otra unidad UTF-16 como `_x` seguido de cuatro dígitos hexadecimales.
- **`includes` de lo que encuentra.** El módulo de una feature incluye los de las features que ve en su classpath.
  Koin no carga dos veces el mismo `Module` (el `object` da siempre la misma instancia), así que una feature que
  llega por dos caminos se carga una vez.
- **La anotación junta lo de Ktorfit** del módulo y de lo que incluye, para que la app valide las instancias
  de Ktorfit de todo lo que carga, también lo indirecto. Si hay un `@KoreModule`, `featureEntry` guarda
  su nombre calificado.
- **El orden es fijo**: por id.

### La app

- **Se marca** con `kore { app() }` (el plugin pasa `kore.app=true`) o con `@Kore` sin `modules`. El plugin propone
  `app()` solo si el módulo aplica `com.android.application` o el plugin `application` de Gradle; se puede forzar.
  Si no se pide ni se infiere `app()`, el plugin omite `kore.app` y el procesador puede reconocer `@Kore` por sí solo.
- **Genera `val koreModules: List<Module>`**: su módulo y el de cada feature que encuentra. Con `@Kore`, sigue siendo
  `AppKore.koinModules`. Sin `@Kore`, es un `val` de primer nivel en el paquete del argumento `kore.package` (el
  plugin pasa el `namespace` de Android o el `group` del proyecto).
- **Excluir:** `kore { exclude(":feature:x") }` pasa `kore.exclude`, y la app no carga ni valida ese módulo.
  Un id se reconoce si aparece en una pista visible o en sus inclusiones. Las clases de las pistas excluidas
  siguen en el classpath y participan en la comprobación de conflictos.
- **Valida como hoy**: cada `@Api` con su instancia de Ktorfit, sin nombres repetidos; ahora sobre todo lo que carga.

### Compatibilidad

- `@KoreModule` y `@Kore(modules = …)` siguen funcionando igual en la `0.3.0`, con un aviso de obsoletas. Si `@Kore`
  lista `modules`, la app carga esas entradas y valida sus pistas, con las inclusiones y el id de origen de cada
  registro de Ktorfit. Si una entrada corresponde a una feature compilada con una versión anterior sin pista, lee
  su manifiesto.
- `fixtures/` queda con el modo viejo, para que el CI pruebe la compatibilidad; la demo usa el nuevo.
- Se quitan en una versión posterior, anotado en el CHANGELOG.

### Detalles de la fase 1

- Una app también publica una pista para usar un solo módulo de Koin generado por proyecto. Sin
  `kore.moduleId`, una app con `@Kore` usa el nombre calificado de la clase y una app sin anotación usa
  `kore.package`. La propiedad de esta última es `val koreModules: List<Module>`. La lista empieza
  por el módulo de la app y sigue con las pistas ordenadas por id.
- La pista registra los ids incluidos directa e indirectamente. Los arrays `providedBy` y `requiredFrom`
  preservan el id original de cada registro de Ktorfit. Un registro que llega por dos rutas se valida
  una sola vez. Los datos son cadenas y viven en `kore`.
- `kore.exclude` se aplica al descubrimiento, también en una feature. Para quitar una feature que otra
  pista ya incluye, hay que excluir también esa otra pista o recompilarla sin la dependencia. El
  procesador informa el conflicto porque Koin carga las inclusiones del `Module` compartido.
- En modo explícito la pista de la app describe solo su propio módulo. Una feature con `@KoreModule` conserva el
  manifiesto y el getter histórico, que devuelve el mismo `Module` que la pista.
- Un módulo con declaraciones de Kore y sin punto de entrada necesita `kore.moduleId`. Sin declaraciones,
  punto de entrada ni opciones de módulo o app, no se genera nada. Un id o nombre de clase repetido entre
  las pistas visibles y la propia se reporta como conflicto.

### El plugin de Gradle

- **Un módulo nuevo, `kore-gradle-plugin`** (`java-gradle-plugin`), con el id `com.gucodero.kore` y la misma versión
  que Kore. Se publica en GitHub Packages con su marcador de plugin; el proyecto agrega ese repositorio en
  `pluginManagement`, con credenciales, como hoy en `dependencyResolutionManagement`.
- **Lo que hace al aplicarse:**
  - Aplica KSP, que el proyecto ya tiene declarado (el plugin no fija su versión).
  - Agrega `kore` (en `commonMain`, o en `implementation` en JVM) y `kore-compiler` en KSP: en multiplataforma,
    `kspCommonMainMetadata`, el directorio generado en `commonMain` y el orden de las tareas que hoy copia el README;
    en un módulo JVM, `ksp`.
  - Pasa `kore.moduleId` (la ruta del proyecto), `kore.package` y `kore.exclude`. Solo pasa `kore.app=true` con
    `app()` explícito o inferido.
- **Opciones:** `kore { app(); exclude(…); compose(); ktorfit() }`. `compose()` y `ktorfit()` agregan `kore-compose` y
  `kore-ktorfit` (y el procesador de Ktorfit en KSP). Las versiones de Kore son las del plugin.
- **Configuración:** `app()` se infiere con `application` o `com.android.application`. El paquete se toma de
  `packageName`, del `namespace` de Android o del `group`, en ese orden. Android sin KMP queda fuera de esta fase.
- **Dependencias:** el plugin siempre declara coordenadas Maven con la versión de Kore incorporada. El build raíz
  de Kore sustituye las coordenadas de los cinco artefactos por los proyectos locales para probar la demo sin
  publicarlos. `ktorfit()` agrega `ktorfit-ksp` en la misma configuración que `kore-compiler`,
  como en los fixtures, sin aplicar el plugin de Ktorfit.
- **Build y publicación:** el build incluido reutiliza `kore.publish` y la versión de la raíz. Las tareas
  `build`, `publishToMavenLocal` y `publish` de la raíz incluyen el plugin; se publica con su marcador.
- **Tests:** TestKit comprueba la configuración KMP y JVM con Kotlin y KSP reales sin resolver los artefactos
  de Kore. La compilación con el procesador real queda para la demo de la fase 3.

### La demo

`samples/desktop` pasa a varias features con el plugin, incluido desde el código (`includeBuild`), sin `@KoreModule`
ni `@Kore`:

- `:core:network`: el `HttpClient` (`@Single`), las dos instancias de Ktorfit (`@KtorfitInstance`) y la API de estado.
- `:feature:notes`: la de hoy (dominio, datos y pantalla), que depende de `:core:network` con `implementation`.
- `:feature:about`: la pantalla «Acerca de» y su ViewModel. Usa la API de estado de `:core:network` con
  `implementation`.
- `:app`: depende solo de las dos features; `:core:network` le llega de forma indirecta, que es lo que la demo prueba.

El test de la app arranca Koin con `koreModules` y pide cada ViewModel, caso de uso y repositorio; y la app corre en
el CI como hoy.

---

## Fases

Cada fase es una rama y un PR a `main`.

1. **El descubrimiento en el procesador. Hecha (#25).** `@KoreModuleHint` en `kore`; los argumentos de KSP; generar
   el `object` y su anotación en cada módulo; `includes` de lo descubierto; `koreModules` en la app;
   Ktorfit validado con las pistas; `exclude`; el aviso de obsoletas. Tests con kctfork: dos compilaciones encadenadas
   (la feature compilada en el classpath de la app), incluida una dependencia indirecta, y cada error nuevo.
2. **El plugin de Gradle. Hecha (#27).** `kore-gradle-plugin`, sus tests con TestKit, su publicación en `release.yml`
   y lo que necesite el CI.
3. **La demo multimódulo. Hecha (#28).** La app marca `app()` porque el DSL de Compose Desktop configura
   su propia aplicación. El `group` da el paquete de `koreModules`. Las dos features incluyen la red con
   `implementation`. La app conecta el efecto de reinicio de «Acerca de» con la señal de recarga de notas.
   El plugin incorpora `testing()` para agregar `kore-test` a las pruebas de notas. La prueba de integración carga
   los registros generados y resuelve los ViewModels, el caso de uso, el repositorio y el cliente HTTP.
4. **La documentación y la `v0.3.0`. Hecha (#29).** El README («Usarlo» pasa a ser el plugin, con la
   configuración a mano como alternativa), la guía, `procesador.md`, la hoja de ruta y el CHANGELOG. El tag
   se pone tras integrar el PR y preparar la sección de la versión en el CHANGELOG.

---

## Pendiente de decidir

- **Cuándo se quitan** `@KoreModule` y `@Kore(modules = …)`: en la `0.4.0` o antes de la `1.0`.
