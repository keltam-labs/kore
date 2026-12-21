# 13-multimodule

`:app` depends directly on both `:tasks` and `:network`. The `:tasks` module also depends on `:network`,
which registers the Ktor client. The remote data source and DTO mappers live in `:tasks`. Kore discovers
the modules at compile time. The app starts a local HTTP server on a free port.

`:app:test` checks the Koin registrations and dispatches `Init` with a mock HTTP engine. `:tasks:test`
runs the feature scenarios.

Set up JDK 17 and the Android SDK. From the root of the Kore repository, run the first command to
open the desktop app. Close the window, then run the second command. The JVM tests check generated
intent dispatch without opening a window.

```sh
./gradlew -p site/tutorial/13-multimodule -Pkore.ios=false :app:run
./gradlew -p site/tutorial/13-multimodule -Pkore.ios=false :app:test :tasks:test
```

To regenerate the site’s test recording, run `npm run record -- 13-multimodule` from `site/`.
