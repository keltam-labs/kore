---
title: Deep links
description: Abre destinos tipados desde URLs en Android, iOS, Desktop y Web.
---

## Declarar un destino

En cada `@KoreScreen` de tipo `Screen`, asigna un patrón a `deepLink` o usa `KoreScreen.NO_LINK`
si la pantalla no admite enlaces. En los diálogos y las hojas inferiores puedes omitir `deepLink`.

```kotlin
@Serializable
data class NoteRoute(
    @SerialName(value = "id") val noteId: Long,
    val tab: String = "texto",
)

@Composable
@KoreScreen(
    route = NoteRoute::class,
    deepLink = "notes/{id}",
)
fun NoteScreen() = Stateful<NoteViewModel> {
    // Contenido de la pantalla.
}

@Composable
@KoreScreen(
    route = OnboardingRoute::class,
    deepLink = KoreScreen.NO_LINK,
)
fun OnboardingScreen() = Stateful<OnboardingViewModel> {
    // Contenido de la pantalla.
}
```

Escribe el patrón sin esquema, dominio ni barra inicial. Cada marcador ocupa un segmento
completo y usa el nombre serial de la propiedad, como `{id}` para `noteId` en el ejemplo.
Incluye en la ruta todos los campos obligatorios. Esto abarca las propiedades del constructor sin
valor predeterminado y los campos marcados con `@Required`, aunque tengan un valor predeterminado.
Puedes pasar como parámetros de consulta los campos opcionales que omitas del patrón.
Por ejemplo, `https://notas.example/notes/42?tab=historial` abre `NoteRoute`
con `noteId = 42` y `tab = "historial"`. Usa la codificación por porcentaje para los valores de la URL.
Con un esquema propio, Kore toma el host como primer segmento de la ruta. Por eso `notas://notes/42`
también coincide con `notes/{id}`.

Si coinciden varios patrones, Kore los compara de izquierda a derecha. En la primera posición donde
difieren, el segmento literal tiene prioridad sobre el marcador. El registro rechaza los patrones
que solo difieren en los nombres de los marcadores. `KoreDestinationRegistry.urlFor(route = route)`
recibe una `KoreObservedRoute` y solo devuelve una URL si lleva al mismo destino con los mismos argumentos.

Para abrir un enlace desde una corrutina, llama a `navigation.open(url = url)` en la instancia de
`KoreNavigation` de la app. Kore valida los argumentos, ejecuta los guards y sigue las redirecciones.
Si ningún patrón coincide, devuelve `KoreNavigationResult.UnknownLink`. Si no puede decodificar los
argumentos, devuelve `KoreNavigationResult.InvalidArguments`. Si el enlace apunta a una pantalla distinta del
destino inicial y ningún guard lo redirige, Kore coloca esa pantalla sobre el destino inicial del host
si este ya está en la pila o sus guards permiten abrirlo.

Si la plataforma te entrega la URL, llama a `KoreDeepLinks.open(url = url)`. Kore pone cada URL en
cola hasta que el `MainHost` más externo pueda procesarla.

## Configurar el proyecto

```json
{
  "basePackage": "com.ejemplo.notas",
  "koreVersion": "0.3.1",
  "deepLinks": {
    "scheme": "notas",
    "domains": ["notas.example"]
  }
}
```

Si omites `--link-scheme`, `kore init` usa `basePackage` como esquema y reemplaza cada `_` por `-`.
En el ejemplo, el esquema predeterminado sería `com.ejemplo.notas`.

Para usar el esquema `notas` y el dominio del ejemplo, ejecuta este comando.

```sh
kore init Notas --package com.ejemplo.notas --link-scheme notas --link-domains notas.example --web
cd Notas
```

Abre `notas://notes/notes` para probar la pantalla inicial. Si usaste el esquema
predeterminado, abre `com.ejemplo.notas://notes/notes`.

Para probar el patrón `notes/{id}`, genera una pantalla con un argumento de ruta desde la raíz
del proyecto.

```sh
kore new screen notes NoteDetail --route-args id
```

Cambia el `deepLink` generado en `NoteDetailScreen.kt` de `notes/note-detail/{id}`
a `notes/{id}`. Vuelve a compilar y abre `notas://notes/42` (o
`com.ejemplo.notas://notes/42` con el esquema predeterminado). La ruta generada
recibe `id` como `String`. En el ejemplo de `NoteRoute` del inicio de la guía, `noteId` es de tipo `Long`.

Si el proyecto ya existe, comprueba que el manifiesto, `Info.plist` y los dominios asociados coincidan
con los valores de `kore.json`.

## Android

Si la `Activity` que inicia la app está en un módulo aparte, agrega `kore-navigation` a ese módulo.
En el manifiesto, agrega este filtro a la `Activity` que monta el host y configura
`android:exported="true"` y `android:launchMode="singleTop"`.

```xml
<intent-filter>
    <action android:name="android.intent.action.VIEW" />
    <category android:name="android.intent.category.DEFAULT" />
    <category android:name="android.intent.category.BROWSABLE" />
    <data android:scheme="notas" />
</intent-filter>
```

```kotlin
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import com.keltam.kore.navigation.KoreDeepLinks

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState = savedInstanceState)
        if (savedInstanceState == null && (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) == 0) {
            intent.dataString?.let(block = KoreDeepLinks::open)
        }
        setContent {
            App()
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent = intent)
        setIntent(intent)
        intent.dataString?.let(block = KoreDeepLinks::open)
    }
}
```

Para App Links, agrega un filtro separado por dominio. `kore init` genera estos filtros
con los dominios de `--link-domains`.

```xml
<intent-filter android:autoVerify="true">
    <action android:name="android.intent.action.VIEW" />
    <category android:name="android.intent.category.DEFAULT" />
    <category android:name="android.intent.category.BROWSABLE" />
    <data android:scheme="http" />
    <data android:scheme="https" />
    <data android:host="notas.example" />
</intent-filter>
```

Sirve `https://notas.example/.well-known/assetlinks.json` por HTTPS sin redirecciones.
Usa el `applicationId` y la huella SHA-256 del certificado que firma la app instalada.
[Verificar App Links](https://developer.android.com/training/app-links/verify-applinks)

```json
[
  {
    "relation": ["delegate_permission/common.handle_all_urls"],
    "target": {
      "namespace": "android_app",
      "package_name": "com.ejemplo.notas",
      "sha256_cert_fingerprints": ["<huella SHA-256 del certificado>"]
    }
  }
]
```

## iOS

En el `Info.plist` del target agrega estas claves dentro del diccionario raíz.
[Registrar un esquema de URL en iOS](https://developer.apple.com/documentation/xcode/defining-a-custom-url-scheme-for-your-app)

```xml
<key>CFBundleURLTypes</key>
<array>
    <dict>
        <key>CFBundleTypeRole</key>
        <string>Viewer</string>
        <key>CFBundleURLName</key>
        <string>$(PRODUCT_BUNDLE_IDENTIFIER)</string>
        <key>CFBundleURLSchemes</key>
        <array><string>notas</string></array>
    </dict>
</array>
```

Swift llama a `MainViewControllerKt.mainViewController()` para crear la vista. En `iosMain`, exporta
la función que abre los enlaces desde el mismo archivo Kotlin, `MainViewController.kt`.

```kotlin
import com.keltam.kore.navigation.KoreDeepLinks

fun openDeepLink(url: String) = KoreDeepLinks.open(url = url)
```

En la vista raíz de SwiftUI, conecta `onOpenURL` a esa función.

```swift
KotlinView()
    .onOpenURL { url in
        MainViewControllerKt.openDeepLink(url: url.absoluteString)
    }
```

Para Universal Links, agrega la capacidad **Associated Domains** al target firmado en
Xcode y añade `applinks:notas.example` por cada dominio. Sirve
`https://notas.example/.well-known/apple-app-site-association` por HTTPS, sin redirecciones
ni extensión. En `appIDs`, combina el prefijo del identificador de la app y el bundle ID.
Ajusta `components` a las rutas de tu app.
[Configurar dominios asociados](https://developer.apple.com/documentation/xcode/supporting-associated-domains)

```json
{
  "applinks": {
    "details": [
      {
        "appIDs": ["ABCDE12345.com.ejemplo.notas"],
        "components": [{ "/": "/notes/*" }]
      }
    ]
  }
}
```

## Desktop

Pasa la URL como primer argumento al iniciar la app. Para Compose Desktop desde Gradle puedes
usar `./gradlew :apps:main:run --args='notas://notes/notes'`.

```kotlin
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import com.keltam.kore.navigation.KoreDeepLinks
import java.net.URI

fun main(args: Array<String>) {
    startKore()
    args.firstOrNull()?.let { url ->
        if (runCatching { URI(url).isAbsolute }.getOrDefault(defaultValue = false)) {
            KoreDeepLinks.open(url = url)
        }
    }
    application {
        Window(
            onCloseRequest = ::exitApplication,
            title = "Notas",
        ) { App() }
    }
}
```

## Web

Monta el `MainHost` más externo una sola vez en el punto de entrada de la app. En JS y Wasm, Kore
lee la URL inicial de `window.location` y ejecuta los guards de navegación. Si llamas a `KoreDeepLinks.open`
antes de montar el host, Kore procesa la URL que le pasaste y omite la URL inicial del navegador.

```kotlin
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.window.ComposeViewport
import com.keltam.kore.navigation.KoreNavHost
import kotlinx.browser.document

@OptIn(ExperimentalComposeUiApi::class)
fun main() {
    startKore()
    ComposeViewport(viewportContainer = document.body!!) {
        KoreNavHost(start = NotesRoute)
    }
}
```

El host muestra en el navegador la URL de la pantalla activa, por ejemplo `/notes/42`. Puedes copiarla
o recargar la página. Los diálogos, las hojas inferiores y las pantallas con `NO_LINK` conservan la URL
de la última pantalla de la pila que admite enlaces. Si no queda ninguna, el navegador vuelve a la ruta
base de la app (`/` por defecto).

`kore init --web` activa `historyApiFallback` en el servidor de desarrollo de JS
y Wasm. El fallback admite rutas con puntos, como `/notes/release-1.2`, y solo
reescribe solicitudes de navegación que aceptan HTML. El servidor entrega directamente los recursos como `main.js`
y los archivos `.wasm`. En desarrollo, abre la app en
`http://localhost:8080<basePath>`, por ejemplo `http://localhost:8080/` con la base
predeterminada o `http://localhost:8080/mi-app/` con la subruta del ejemplo.

### Desplegar en una subruta

Para desplegar bajo una subruta como `/mi-app/`, usa `--web-base-path` al generar el proyecto.

```sh
kore init Notas --package com.ejemplo.notas --web --web-base-path /mi-app/
```

La plantilla escribe `<base href="/mi-app/">` en los dos
`index.html` y guarda la ruta en `web.basePath` de `kore.json`. Por defecto usa
`<base href="/">` para que el navegador cargue `main.js` desde la raíz aunque abras
un enlace profundo. Para configurar la base a mano, usa los archivos `index.html` de `jsMain` y `wasmJsMain`
y ajusta `webpack.config.d/history-api-fallback.js` para servir la app bajo esa base en desarrollo.

Publica los archivos en esa subruta y configura el servidor para servir primero
los recursos existentes y reescribir las rutas de navegación de la app a
`/mi-app/index.html`. El navegador carga los recursos desde `/mi-app/` incluso
al recargar `/mi-app/notes/42`. Kore busca el patrón `notes/{id}` a partir de la ruta base
y mantiene las URL del historial dentro de `/mi-app/`.

En GitHub Pages, si publicas en `https://usuario.github.io/mi-app/`, usa
`--web-base-path /mi-app/` y copia el `index.html` generado a `404.html` junto a
él en la raíz de los archivos publicados. Pages sirve ese HTML en la URL
solicitada con estado HTTP 404.
