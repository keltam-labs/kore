---
title: Deep links
description: Open typed destinations from URLs on Android, iOS, Desktop and Web.
---

## Declare a destination

Each `@KoreScreen` of type `Screen` declares a pattern or uses `KoreScreen.NO_LINK` to opt out
of link resolution. Dialogs and sheets can omit `deepLink`.

```kotlin
@Serializable
data class NoteRoute(
    @SerialName(value = "id") val noteId: Long,
    val tab: String = "text",
)

@Composable
@KoreScreen(
    route = NoteRoute::class,
    deepLink = "notes/{id}",
)
fun NoteScreen() = Stateful<NoteViewModel> {
    // Screen content.
}

@Composable
@KoreScreen(
    route = OnboardingRoute::class,
    deepLink = KoreScreen.NO_LINK,
)
fun OnboardingScreen() = Stateful<OnboardingViewModel> {
    // Screen content.
}
```

Write the pattern without a scheme, domain or leading slash. Each placeholder occupies a full
segment and uses the property's serial name, such as `{id}` for `noteId` in the example.
Every argument without a default value must appear in the path. The query accepts arguments
with defaults that the path omits. For example,
`https://notes.example/notes/42?tab=history` opens `NoteRoute` with `noteId = 42` and `tab = "history"`.
Use percent encoding for URL values. If several patterns match, a literal segment takes priority
at the first position where it differs from a placeholder.
The registry rejects patterns that differ only in a placeholder name.
`KoreDestinationRegistry.urlFor(route = route)` returns a URL only if resolving it yields
the same destination and arguments.

From a coroutine, call `navigation.open(url = url)` on the app's `KoreNavigation` instance.
Opening a link validates the arguments, runs the guards and applies their redirects.
If no destination matches, it returns `KoreNavigationResult.UnknownLink`. The destination opens
on top of its host's start destination. To pass a URL from the platform, use `KoreDeepLinks.open(url = url)`.
If the host hasn't mounted yet, Kore keeps the URL until `MainHost` mounts.

## Configure the project

```json
{
  "basePackage": "com.example.notes",
  "koreVersion": "0.2.0",
  "deepLinks": {
    "scheme": "notes",
    "domains": ["notes.example"]
  }
}
```

The default scheme comes from `basePackage` with `_` replaced by `-`. For
`com.example.notes`, `kore init` generates the scheme `com.example.notes` if you omit
`--link-scheme`.

To use the `notes` scheme and the example domain, generate the project with this command.

```sh
kore init Notes --package com.example.notes --link-scheme notes --link-domains notes.example --web
cd Notes
```

Open `notes://notes/notes` to test the start screen. If you used the default scheme,
open `com.example.notes://notes/notes`.

To test the `notes/{id}` pattern, first generate the parameterized screen from the project root.

```sh
kore new screen notes NoteDetail --route-args id
```

Change the generated `deepLink` in `NoteDetailScreen.kt` from `notes/note-detail/{id}`
to `notes/{id}`. Rebuild and open `notes://notes/42` (or
`com.example.notes://notes/42` with the default scheme). The generated route
takes `id` as a `String`.

In an existing project, synchronize the values in `kore.json` with the manifest,
plist and associated domains as appropriate.

## Android

Add `kore-navigation` to the Activity module if it's a separate launcher. In the manifest,
add this filter to the Activity that mounts the host and set
`android:exported="true"` and `android:launchMode="singleTop"`.

```xml
<intent-filter>
    <action android:name="android.intent.action.VIEW" />
    <category android:name="android.intent.category.DEFAULT" />
    <category android:name="android.intent.category.BROWSABLE" />
    <data android:scheme="notes" />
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

For App Links, add a separate filter for each domain. `kore init` generates these filters
from the domains in `--link-domains`.

```xml
<intent-filter android:autoVerify="true">
    <action android:name="android.intent.action.VIEW" />
    <category android:name="android.intent.category.DEFAULT" />
    <category android:name="android.intent.category.BROWSABLE" />
    <data android:scheme="http" />
    <data android:scheme="https" />
    <data android:host="notes.example" />
</intent-filter>
```

Serve `https://notes.example/.well-known/assetlinks.json` over HTTPS without redirects.
Use the `applicationId` and SHA-256 fingerprint of the certificate that signs the installed app.
[Verify App Links](https://developer.android.com/training/app-links/verify-applinks)

```json
[
  {
    "relation": ["delegate_permission/common.handle_all_urls"],
    "target": {
      "namespace": "android_app",
      "package_name": "com.example.notes",
      "sha256_cert_fingerprints": ["<SHA-256 certificate fingerprint>"]
    }
  }
]
```

## iOS

In the target's `Info.plist`, add these keys to the root dictionary.
[Register a URL scheme on iOS](https://developer.apple.com/documentation/xcode/defining-a-custom-url-scheme-for-your-app)

```xml
<key>CFBundleURLTypes</key>
<array>
    <dict>
        <key>CFBundleTypeRole</key>
        <string>Viewer</string>
        <key>CFBundleURLName</key>
        <string>$(PRODUCT_BUNDLE_IDENTIFIER)</string>
        <key>CFBundleURLSchemes</key>
        <array><string>notes</string></array>
    </dict>
</array>
```

In `iosMain`, Swift calls `MainViewControllerKt.mainViewController()` to create the view.
In the same `MainViewController.kt` file, export a function to open links.

```kotlin
import com.keltam.kore.navigation.KoreDeepLinks

fun openDeepLink(url: String) = KoreDeepLinks.open(url = url)
```

In the root SwiftUI view, connect `onOpenURL` to that function.

```swift
KotlinView()
    .onOpenURL { url in
        MainViewControllerKt.openDeepLink(url: url.absoluteString)
    }
```

For Universal Links, add the **Associated Domains** capability to the signed target in
Xcode and add an entry like `applinks:notes.example` for each domain. Serve
`https://notes.example/.well-known/apple-app-site-association` over HTTPS with no redirects
or file extension. In `appIDs`, combine the app ID prefix and bundle ID.
Adjust `components` to match your app's paths.
[Configure associated domains](https://developer.apple.com/documentation/xcode/supporting-associated-domains)

```json
{
  "applinks": {
    "details": [
      {
        "appIDs": ["ABCDE12345.com.example.notes"],
        "components": [{ "/": "/notes/*" }]
      }
    ]
  }
}
```

## Desktop

Pass the URL as the first argument at startup. For Compose Desktop with Gradle, you can
use `./gradlew :apps:main:run --args='notes://notes/notes'`.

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
            title = "Notes",
        ) { App() }
    }
}
```

## Web

Use the main host at the entry point. On JS and Wasm, `BrowserHistory` reads
`window.location` when the outermost `MainHost` mounts and applies the guards. Mount
the host once and let it read the URL.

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

The host writes the URL of the active linkable screen, such as `/notes/42`. You can
copy it or reload it. Dialogs, sheets and `NO_LINK` keep the URL of the last linkable
screen still on the back stack. If that screen leaves the back stack, the URL
returns to `/`.

`kore init --web` enables `historyApiFallback` on the JS and Wasm development server.
The fallback accepts paths with dots, such as `/notes/release-1.2`, and only rewrites
navigation requests that accept HTML. The server serves assets such as `main.js`
and `.wasm` files directly. During development, open the app at
`http://localhost:8080<basePath>`, for example `http://localhost:8080/` with the default
base or `http://localhost:8080/my-app/` with the example subpath.

### Deploy to a subpath

To deploy under a subpath such as `/my-app/`, use `--web-base-path` when generating the project.

```sh
kore init Notes --package com.example.notes --web --web-base-path /my-app/
```

The template writes `<base href="/my-app/">` to both `index.html` files
and stores the path in `web.basePath` in `kore.json`. By default it uses
`<base href="/">` so the browser loads `main.js` from the root even when you open
a deep link. To configure the base manually, use the `index.html` files in `jsMain` and `wasmJsMain`
and adjust `webpack.config.d/history-api-fallback.js` to serve the app under that base in development.

Publish the files under that subpath and configure the server to serve existing assets first
and rewrite app navigation paths to `/my-app/index.html`. The browser loads assets from
`/my-app/` even when you reload `/my-app/notes/42`. Kore reads the `notes/{id}` pattern
under the base and writes history URLs within `/my-app/`.

On GitHub Pages, if you publish at `https://user.github.io/my-app/`, use
`--web-base-path /my-app/` and copy the generated `index.html` to `404.html` alongside
it in the root of the published files. Pages serves that HTML at the requested URL
with HTTP status 404.
