---
title: Deep links
description: Abre destinos tipados desde URLs en Android, iOS, Desktop y Web.
---

## Declarar un destino

Cada `@KoreScreen` de tipo `Screen` declara un patrón o usa `KoreScreen.NO_LINK` para
excluirse de la resolución. Los diálogos y las hojas pueden omitir `deepLink`.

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
Cada argumento sin valor por defecto debe aparecer en el camino. La query admite los
argumentos con valor por defecto que quedaron fuera del camino. Por ejemplo,
`https://notas.example/notes/42?tab=historial` abre `NoteRoute` con `noteId = 42` y `tab = "historial"`.
Codifica los valores de la URL con percent-encoding. En caso de coincidencias, un segmento
literal tiene prioridad en la primera posición que lo distingue de un marcador.
El registro rechaza patrones cuya única diferencia sea el nombre de un marcador.
`KoreDestinationRegistry.urlFor(route = route)` solo devuelve una URL si al resolverla se recuperan
el mismo destino y los mismos argumentos.

Desde una corrutina, llama a `navigation.open(url = url)` sobre la instancia de `KoreNavigation`
de la app. La apertura valida los argumentos, pasa por los guards y aplica sus redirects.
Si ningún destino coincide devuelve `KoreNavigationResult.UnknownLink`. El destino se abre
sobre el inicio de su host. Para entregar una URL de la plataforma, usa `KoreDeepLinks.open(url = url)`.
Si el host aún no está montado, Kore guarda la URL hasta que se monta `MainHost`.

## Configurar el proyecto

```json
{
  "basePackage": "com.ejemplo.notas",
  "koreVersion": "0.2.0",
  "deepLinks": {
    "scheme": "notas",
    "domains": ["notas.example"]
  }
}
```

El esquema predeterminado se deriva de `basePackage` sustituyendo `_` por `-`. Para
`com.ejemplo.notas`, `kore init` genera el esquema `com.ejemplo.notas` si omites
`--link-scheme`.

Para usar el esquema `notas` y el dominio del ejemplo, genera el proyecto así:

```sh
kore init Notas --package com.ejemplo.notas --link-scheme notas --link-domains notas.example --web
cd Notas
```

Abre `notas://notes/notes` para probar la pantalla inicial. Si usaste el esquema
predeterminado, abre `com.ejemplo.notas://notes/notes`.

Para probar el patrón `notes/{id}`, genera primero la pantalla parametrizada desde
la raíz del proyecto:

```sh
kore new screen notes NoteDetail --route-args id
```

Cambia el `deepLink` generado en `NoteDetailScreen.kt` de `notes/note-detail/{id}`
a `notes/{id}`. Vuelve a compilar y abre `notas://notes/42` (o
`com.ejemplo.notas://notes/42` con el esquema predeterminado). La ruta generada
recibe `id` como `String`.

En un proyecto existente, sincroniza los valores de `kore.json` con el manifiesto,
el plist y los dominios asociados según corresponda.

## Android

Agrega `kore-navigation` al módulo de la Activity si es un launcher separado. En el
manifiesto, agrega este filtro a la Activity que monta el host y configura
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

En `iosMain`, Swift llama a `MainViewControllerKt.mainViewController()` para crear la vista.
En el mismo archivo `MainViewController.kt`, exporta una función para abrir enlaces.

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
Ajusta `components` a los caminos que corresponden a tu app.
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

Entrega la URL como primer argumento al arrancar. Para Compose Desktop desde Gradle puedes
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

Usa el host principal en el punto de entrada. En JS y Wasm, `BrowserHistory` lee
`window.location` al montar el `MainHost` más externo y aplica los guards. Basta con
montar el host una vez y dejarle la lectura de la URL.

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

El host escribe la URL de la pantalla enlazable activa, como `/notes/42`. Puedes
copiarla o recargarla. Los diálogos, las hojas y `NO_LINK` conservan la URL de la
última pantalla enlazable que siga en la pila. Si la pila pierde esa pantalla, la
URL vuelve a `/`.

`kore init --web` activa `historyApiFallback` en el servidor de desarrollo de JS
y Wasm. El fallback admite rutas con puntos, como `/notes/release-1.2`, y solo
reescribe solicitudes de navegación que aceptan HTML. Los recursos como `main.js`
y los archivos `.wasm` se sirven como archivos. En desarrollo, abre la app en
`http://localhost:8080<basePath>`, por ejemplo `http://localhost:8080/` con la base
predeterminada o `http://localhost:8080/mi-app/` con la subruta del ejemplo.

### Desplegar en una subruta

Para desplegar bajo una subruta como `/mi-app/`, usa `--web-base-path` al generar el proyecto:

```sh
kore init Notas --package com.ejemplo.notas --web --web-base-path /mi-app/
```

La plantilla escribe `<base href="/mi-app/">` en los dos
`index.html` y guarda la ruta en `web.basePath` de `kore.json`. Por defecto usa
`<base href="/">` para que el navegador cargue `main.js` desde la raíz aunque abras
una ruta profunda. Para configurar la base a mano, usa los archivos `index.html` de `jsMain` y `wasmJsMain`
y ajusta `webpack.config.d/history-api-fallback.js` para servir la app bajo esa base en desarrollo.

Publica los archivos en esa subruta y configura el servidor para servir primero
los recursos existentes y reescribir las rutas de navegación de la app a
`/mi-app/index.html`. El navegador carga los recursos desde `/mi-app/` incluso
al recargar `/mi-app/notes/42`. Kore lee el patrón `notes/{id}` debajo de la base
y escribe las URLs del historial dentro de `/mi-app/`.

En GitHub Pages, si publicas en `https://usuario.github.io/mi-app/`, usa
`--web-base-path /mi-app/` y copia el `index.html` generado a `404.html` junto a
él en la raíz de los archivos publicados. Pages sirve ese HTML en la URL
solicitada con estado HTTP 404.
