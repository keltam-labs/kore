# Kore

Framework MVI para Kotlin Multiplatform y Compose Multiplatform (Android, iOS, Desktop y Web).

Un procesador KSP escribe el código repetitivo de la capa de presentación: el despacho de cada
intent a su `@Action` y el registro en Koin de los ViewModels y de las APIs de Ktorfit.

| Artefacto | Qué trae |
|---|---|
| `com.gucodero.kore:kore` | Las anotaciones y el runtime MVI: `KoreViewModel`, `UiState`, `UiIntent`, `UiEffect`, `UiSubstate`, `AppSignal`, `ResourceState` |
| `com.gucodero.kore:kore-compose` | La capa de Compose: `Stateful`, los substates (diálogo, bottom sheet, snackbar), `ScreenPreview` |
| `com.gucodero.kore:kore-ktorfit` | `@Api` y `@KtorfitInstance` para registrar APIs de Ktorfit en Koin |
| `com.gucodero.kore:kore-compiler` | El procesador KSP |

En construcción: el plan está en [`doc/plan.md`](doc/plan.md).

## Usarlo

Los artefactos se publican en el GitHub Packages de este repo. Aunque el repo es público, GitHub Packages pide
un token de GitHub con `read:packages` para descargar paquetes de Maven. En local va en `~/.gradle/gradle.properties`, nunca en el repo:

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

Para probar los ViewModels está `com.gucodero.kore:kore-test`; cómo se usa, en
[Testear un ViewModel](doc/testear.md).

## Desarrollo

```bash
./gradlew build                    # todos los targets (iOS solo en macOS)
./gradlew build -Pkore.ios=false   # sin iOS, como el job rápido del CI
./gradlew publishToMavenLocal      # para probar en otro proyecto con mavenLocal()
```

`gradlew` necesita un JDK: si no hay `java` en el `PATH`, sirve el de Android Studio
(`export JAVA_HOME="$HOME/Applications/Android Studio.app/Contents/jbr/Contents/Home"`). El JDK 17 de las
toolchains lo baja Gradle si falta.

El [CI](.github/workflows/ci.yml) corre en cada PR, en cada push a `main` y a mano (*Run workflow*), con dos
jobs: `build`, en Linux y sin iOS, que es la verificación rápida, y `build-macos`, que compila y prueba todos los
targets, iOS incluido, como el release. Así un fallo de iOS aparece antes de poner el tag. `build` también corre
`publishToMavenLocal` y comprueba que quedaron el POM y el `.module` de los cuatro artefactos en el `~/.m2` del
runner, para que un error al generar la publicación tampoco espere al tag.

### Publicar una versión

Un tag `vX.Y.Z` sobre un commit de `main` publica todos los artefactos con la versión `X.Y.Z`
([`release.yml`](.github/workflows/release.yml), en macOS para incluir iOS). Se pone anotado, desde `main` al día:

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
