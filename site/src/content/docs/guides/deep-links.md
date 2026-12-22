---
title: Deep links
description: Open typed destinations from URLs on Android, iOS, Desktop and Web.
---

## Declare a destination

For each `@KoreScreen` of type `Screen`, set `deepLink` to a pattern or to `KoreScreen.NO_LINK`
to keep the screen out of link resolution. You can omit `deepLink` for dialogs and sheets.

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
Include all required fields in the path. These include constructor properties without defaults and
fields marked `@Required`, even if they have defaults. You can pass optional fields omitted from
the pattern as query parameters.
For example, `https://notes.example/notes/42?tab=history` opens `NoteRoute` with `noteId = 42` and
`tab = "history"`. Percent-encode the values. For a custom scheme, Kore treats the host as the first
path segment, so `notes://notes/42` also matches `notes/{id}`.

If several patterns match, Kore compares them from left to right. At the first difference, a literal
wins over a placeholder. The registry rejects patterns that differ only in placeholder names.
`KoreDestinationRegistry.urlFor(route = route)` takes a `KoreObservedRoute` and returns a URL only
if it resolves to the same destination with the same arguments.

To open a link from a coroutine, call `navigation.open(url = url)` on the app’s `KoreNavigation`.
Kore validates the arguments, runs the guards and follows redirects. It returns
`KoreNavigationResult.UnknownLink` if no pattern matches and `KoreNavigationResult.InvalidArguments`
if it can’t decode the arguments. If the link points to a different screen and no guard redirects it,
Kore puts that screen above the host’s start destination, provided the start destination is already
on the stack or its guards allow it.

For URLs that come from the platform, call `KoreDeepLinks.open(url = url)`. Kore queues each URL
until the outermost `MainHost` can handle it.

## Configure the project

```json
{
  "basePackage": "com.example.notes",
  "koreVersion": "0.3.1",
  "deepLinks": {
    "scheme": "notes",
    "domains": ["notes.example"]
  }
}
```

If you omit `--link-scheme`, `kore init` uses `basePackage` as the scheme and replaces each `_`
with `-`. In this example the default would be `com.example.notes`.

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
`com.example.notes://notes/42` with the default scheme). The generated route takes `id` as a `String`.
In the `NoteRoute` example at the top of this guide, `noteId` is a `Long`.

In an existing project, make sure the manifest, `Info.plist` and associated domains match `kore.json`.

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

Swift calls `MainViewControllerKt.mainViewController()` to create the view. In `iosMain`, export
the link handler from the same Kotlin file, `MainViewController.kt`.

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

Mount the outermost `MainHost` once at the app’s entry point. On JS and Wasm, Kore reads the initial
URL from `window.location` and runs the navigation guards. If you queue a URL with `KoreDeepLinks.open`
before the host mounts, Kore skips the initial browser URL.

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
screen still on the back stack. If no linkable screen remains, the URL returns to the app’s base path (`/` by default).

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
