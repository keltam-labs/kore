# Plan de la 0.3.0: multimódulo sin configuración

La `0.3.0` es la segunda etapa de la [hoja de ruta](hoja-de-ruta.md). Hoy cada feature declara una clase
`@KoreModule` y la app la lista en `@Kore(modules = …)`: dos pasos a mano por módulo, y si uno se olvida, el módulo de
Koin de la feature no se carga. Además, configurar KSP en un módulo multiplataforma lleva varias líneas que se copian
del README. Al terminar esta etapa, una feature no declara nada y la app solo se marca como app:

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
| 1. El descubrimiento en el procesador | Pendiente |
| 2. El plugin de Gradle | Pendiente |
| 3. La demo multimódulo | Pendiente |
| 4. La documentación y la `v0.3.0` | Pendiente |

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

Cada módulo Gradle que corre Kore genera, en `com.gucodero.kore.generated`, un `object` público con su módulo de
Koin y una anotación con lo que la app necesita saber de él:

```kotlin
// Generado en la feature :feature:notes
@KoreModuleHint(
    id = ":feature:notes",
    ktorfitProvided = […], ktorfitRequiredBy = […], ktorfitRequired = […],   // lo que hoy lleva el manifiesto
)
public object KoreModule_feature_notes {
    public val module: Module = module { includes(notesLocalModule, KoreModule_core_network.module) }
}
```

- **El nombre sale del id del módulo**, que es único en el build: la ruta del proyecto Gradle (`:feature:notes` →
  `KoreModule_feature_notes`). Lo pasa el plugin como argumento de KSP (`kore.moduleId`). Sin plugin, el id es el
  nombre calificado del `@KoreModule`, como hoy.
- **`includes` de lo que encuentra.** El módulo de una feature incluye los de las features que ve en su classpath.
  Koin no carga dos veces el mismo `Module` (el `object` da siempre la misma instancia), así que una feature que
  llega por dos caminos se carga una vez.
- **La anotación junta lo de Ktorfit** del módulo y de lo que incluye, para que la app valide las instancias de
  Ktorfit de todo lo que carga, también lo indirecto. Reemplaza al manifiesto (`<Entrada>Manifest`) en el modo nuevo.
- **El orden es fijo**: por id.

### La app

- **Se marca** con `kore { app() }` (el plugin pasa `kore.app=true`) o con `@Kore` sin `modules`. El plugin propone
  `app()` solo si el módulo aplica `com.android.application` o el plugin `application` de Gradle; se puede forzar.
- **Genera `val koreModules: List<Module>`**: su módulo y el de cada feature que encuentra. Con `@Kore`, sigue siendo
  `AppKore.koinModules`. Sin `@Kore`, es un `val` de primer nivel en el paquete del argumento `kore.package` (el
  plugin pasa el `namespace` de Android o el `group` del proyecto).
- **Excluir:** `kore { exclude(":feature:x") }` pasa `kore.exclude`, y la app no carga ese módulo (ni lo valida). Un
  id que no existe es un error.
- **Valida como hoy**: cada `@Api` con su instancia de Ktorfit, sin nombres repetidos; ahora sobre todo lo que carga.

### Compatibilidad

- `@KoreModule` y `@Kore(modules = …)` siguen funcionando igual en la `0.3.0`, con un aviso de obsoletas. Si `@Kore`
  lista `modules`, la app usa esa lista y no descubre: un proyecto se pasa al modo nuevo cuando quiere.
- `fixtures/` queda con el modo viejo, para que el CI pruebe la compatibilidad; la demo usa el nuevo.
- Se quitan en una versión posterior, anotado en el CHANGELOG.

### El plugin de Gradle

- **Un módulo nuevo, `kore-gradle-plugin`** (`java-gradle-plugin`), con el id `com.gucodero.kore` y la misma versión
  que Kore. Se publica en GitHub Packages con su marcador de plugin; el proyecto agrega ese repositorio en
  `pluginManagement`, con credenciales, como hoy en `dependencyResolutionManagement`.
- **Lo que hace al aplicarse:**
  - Aplica KSP, que el proyecto ya tiene declarado (el plugin no fija su versión).
  - Agrega `kore` (en `commonMain`, o en `implementation` en JVM) y `kore-compiler` en KSP: en multiplataforma,
    `kspCommonMainMetadata`, el directorio generado en `commonMain` y el orden de las tareas que hoy copia el README;
    en un módulo JVM, `ksp`.
  - Pasa `kore.moduleId` (la ruta del proyecto), `kore.app`, `kore.package` y `kore.exclude`.
- **Opciones:** `kore { app(); exclude(…); compose(); ktorfit() }`. `compose()` y `ktorfit()` agregan `kore-compose` y
  `kore-ktorfit` (y el procesador de Ktorfit en KSP). Las versiones de Kore son las del plugin.
- **Tests:** con Gradle TestKit, un build de prueba multiplataforma y uno JVM que se configuran y compilan.

### La demo

`samples/desktop` pasa a varias features con el plugin, incluido desde el código (`includeBuild`), sin `@KoreModule`
ni `@Kore`:

- `:core:network`: el `HttpClient` y la instancia de Ktorfit (`@Single`, `@KtorfitInstance`).
- `:feature:notes`: la de hoy (dominio, datos y pantalla), que depende de `:core:network` con `implementation`.
- `:feature:about`: la pantalla «Acerca de», que hoy está en la app.
- `:app`: depende solo de las dos features; `:core:network` le llega de forma indirecta, que es lo que la demo prueba.

El test de la app arranca Koin con `koreModules` y pide cada ViewModel, caso de uso y repositorio; y la app corre en
el CI como hoy.

---

## Fases

Cada fase es una rama y un PR a `main`.

1. **El descubrimiento en el procesador.** `@KoreModuleHint` en `kore`; los argumentos de KSP; generar el `object` y su
   anotación en cada módulo; `includes` de lo descubierto; `koreModules` en la app; Ktorfit validado con las pistas;
   `exclude`; el aviso de obsoletas. Tests con kctfork: dos compilaciones encadenadas (la feature compilada en el
   classpath de la app), incluida una dependencia indirecta, y cada error nuevo.
2. **El plugin de Gradle.** `kore-gradle-plugin`, sus tests con TestKit, su publicación en `release.yml` y lo que
   necesite el CI.
3. **La demo multimódulo.** `samples/desktop` partido en features con el plugin, como arriba, con sus tests.
4. **La documentación y la `v0.3.0`.** El README («Usarlo» pasa a ser el plugin, con la configuración a mano como
   alternativa), la guía, `procesador.md`, la hoja de ruta, el CHANGELOG y el tag.

---

## Pendiente de decidir

- **El nombre del `val` de la app** sin `@Kore`: `koreModules` en el paquete de la app, como arriba, o una función
  `koreModules()`.
- **Si el plugin infiere `app()`** por `com.android.application` y `application`, o se pide siempre explícito.
- **Cuándo se quitan** `@KoreModule` y `@Kore(modules = …)`: en la `0.4.0` o antes de la `1.0`.
