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

## Desarrollo

```bash
./gradlew build                    # todos los targets (iOS solo en macOS)
./gradlew build -Pkore.ios=false   # sin iOS, como el CI
./gradlew publishToMavenLocal      # para probar en otro proyecto con mavenLocal()
```

`gradlew` necesita un JDK: si no hay `java` en el `PATH`, sirve el de Android Studio
(`export JAVA_HOME="$HOME/Applications/Android Studio.app/Contents/jbr/Contents/Home"`). El JDK 17 de las
toolchains lo baja Gradle si falta.

### Publicar una versión

Un tag `vX.Y.Z` en `main` publica todos los artefactos con la versión `X.Y.Z`
([`release.yml`](.github/workflows/release.yml), en macOS para incluir iOS):

```bash
git tag v0.1.0 && git push origin v0.1.0
```

## Licencia

[MIT](LICENSE).
