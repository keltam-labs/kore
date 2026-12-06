# Kore

Framework MVI para Kotlin Multiplatform y Compose Multiplatform (Android, iOS, Desktop y Web).

El objetivo: que el ViewModel declare con `@Action` qué función atiende cada intent y que un procesador KSP escriba
el código repetitivo de la capa de presentación, el despacho de cada intent a su `@Action` y el registro en Koin de
los ViewModels y de las APIs de Ktorfit.

## Estado

**En desarrollo y sin ninguna versión publicada.** Están terminadas las fases 0 (Gradle, CI y publicación) y 1 (el
runtime `kore` y su soporte de tests). El procesador, la capa de Compose y el soporte de Ktorfit todavía no
existen. La primera versión será la `0.1.0`, al cerrar la fase 5. El plan, con el estado de cada fase, está en
[`doc/plan.md`](doc/plan.md).

| Artefacto | Estado | Qué trae |
|---|---|---|
| `com.gucodero.kore:kore` | Hecho, con tests (fase 1) | Las anotaciones y el runtime MVI: `KoreViewModel`, `UiState`, `UiIntent`, `UiEffect`, `UiSubstate`, `AppSignal`, `ResourceState` |
| `com.gucodero.kore:kore-test` | Hecho, con tests (fase 1) | El soporte para testear un `KoreViewModel` en `commonTest`: `runKoreTest { }`, `awaitIdle`, `awaitUiState`. Trae `kotlinx-coroutines-test` como `api`. Se agrega en `commonTest`, no en `commonMain` |
| `com.gucodero.kore:kore-compiler` | Vacío: fase 2 | Será el procesador KSP: generará el despacho de intents y el registro en Koin |
| `com.gucodero.kore:kore-compose` | Vacío: fase 3 | Será la capa de Compose: `Stateful`, los substates (diálogo, bottom sheet, snackbar), `ScreenPreview` |
| `com.gucodero.kore:kore-ktorfit` | Vacío: fase 4 | Tendrá `@Api` y `@KtorfitInstance`, para registrar APIs de Ktorfit en Koin |

Los tres artefactos vacíos se publican igual, con la misma versión que los demás, pero no traen nada que usar.
Mientras no exista el procesador, `@KoreModel`, `@Action`, `@Kore` y `@KoreModule` no generan nada: el despacho de
intents se conecta a mano con `bindKoreIntents` (pide `@OptIn(KoreInternalApi::class)`) y el ViewModel se registra a
mano en Koin.

## Usarlo

Todavía no hay versión publicada. Para probar Kore en otro proyecto antes de la `0.1.0`, se publica en el `~/.m2`
local con `./gradlew publishToMavenLocal` y el proyecto lo pide con `mavenLocal()` y la versión `0.0.0-local`.

Desde la `0.1.0`, los artefactos estarán en el GitHub Packages de este repo. Aunque el repo es público, GitHub
Packages pide un token de GitHub con `read:packages` para descargar paquetes de Maven. En local va en
`~/.gradle/gradle.properties`, nunca en el repo:

```properties
gucodero.gpr.user=gucodero
gucodero.gpr.token=<token con read:packages>
```

```kotlin
// settings.gradle.kts
dependencyResolutionManagement {
    repositories {
        maven("https://maven.pkg.github.com/gucodero/kore") {
            credentials {
                username = providers.gradleProperty("gucodero.gpr.user").orNull
                password = providers.gradleProperty("gucodero.gpr.token").orNull
            }
            content { includeGroup("com.gucodero.kore") }
        }
    }
}
```

Lo que conviene saber del runtime:

- **Escritorio.** En Desktop (JVM), `kore` trae `kotlinx-coroutines-swing` en tiempo de ejecución, así que
  `Dispatchers.Main` es el hilo de eventos de Swing, el de Compose Desktop, y la app no tiene que agregarlo. Una app
  JVM que quiera otro `Dispatchers.Main` tiene que excluir esa dependencia.
- **Hilos.** El ViewModel vive en el `main` de su `DispatcherProvider` (el hilo principal, en la app). Los intents se
  pueden enviar y el estado leer desde cualquier hilo; cambiar el estado o los substates va en `main`. La regla
  completa está en el KDoc de `KoreViewModel`.
- **`setUiState { }`.** El reductor puede correr más de una vez: debe ser puro y no puede suspender. Lo que hay que
  esperar se calcula antes: `val items = repository.load(); setUiState { copy(items = items) }`.
- **Errores no atrapados.** Un error que se escapa de una `@Action` no tumba la app: el runtime lo atrapa y, por
  defecto, imprime su traza. `UncaughtIntentErrors.install { }` es opcional: sirve para mandarlos a un reporte de
  fallos o a un log propio.

Para probar los ViewModels está `com.gucodero.kore:kore-test`. `runKoreTest { }` instala en
`KoreDispatchers.provider` un mismo dispatcher de test en `main` y en `default`, y con él Kore no toca
`Dispatchers.Main`, así que no hace falta `Dispatchers.setMain`. La guía está en [Testear un ViewModel](doc/testear.md).

## Desarrollo

```bash
./gradlew build                    # todos los targets (iOS solo en macOS)
./gradlew build -Pkore.ios=false   # sin iOS, como el job rápido del CI
./gradlew publishToMavenLocal      # para probar en otro proyecto con mavenLocal() (versión 0.0.0-local)
```

`gradlew` necesita un JDK: si no hay `java` en el `PATH`, sirve el de Android Studio
(`export JAVA_HOME="$HOME/Applications/Android Studio.app/Contents/jbr/Contents/Home"`). El JDK 17 de las
toolchains lo baja Gradle si falta.

El [CI](.github/workflows/ci.yml) corre en cada PR, en cada push a `main` y a mano (*Run workflow*), con dos
jobs: `build`, en Linux y sin iOS, que es la verificación rápida, y `build-macos`, que compila y prueba todos los
targets, iOS incluido, como el release. Así un fallo de iOS aparece antes de poner el tag. `build` también corre
`publishToMavenLocal` y comprueba que quedaron el POM y el `.module` de los cinco artefactos en el `~/.m2` del
runner, para que un error al generar la publicación tampoco espere al tag.

### Publicar una versión

Un tag `vX.Y.Z` sobre un commit de `main` publica todos los artefactos con la versión `X.Y.Z`
([`release.yml`](.github/workflows/release.yml), en macOS para incluir iOS). El primero será `v0.1.0`, al cerrar la
fase 5 del plan. Se pone anotado, desde `main` al día:

```bash
git switch main && git pull --ff-only && git tag -a vX.Y.Z -m "Kore X.Y.Z" && git push origin vX.Y.Z
```

El workflow falla antes de compilar si el tag no tiene exactamente la forma `vX.Y.Z` (sin sufijos como `-rc1`) o
si su commit no está en `main`; en ese caso no se publica nada y basta con borrar el tag
(`git push origin :refs/tags/vX.Y.Z && git tag -d vX.Y.Z`).

El release compila y prueba todo antes de subir el primer artefacto, pero la subida no es atómica: si falla a
mitad (por ejemplo, por la red), quedan unos artefactos con la versión `X.Y.Z` y otros sin ella. GitHub Packages
no deja volver a subir una versión que ya existe, así que «Re-run failed jobs» falla en el primer artefacto que
ya subió. Hay dos salidas:

- Borrar en GitHub Packages la versión `X.Y.Z` de cada paquete que alcanzó a subir (en la página del paquete,
  *Package settings* › *Manage versions*) y volver a correr el workflow.
- Dejar ese número y publicar la siguiente versión, `vX.Y.(Z+1)`, desde el mismo commit.

## Licencia

[MIT](LICENSE).
