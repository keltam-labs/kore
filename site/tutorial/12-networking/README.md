# 12-networking

Kore registers the Ktor client with `@HttpClientInstance` and generates `TasksRemoteDSImpl` from
`TasksRemoteDS`. The app starts a local HTTP server on a free port. The tests use `fakeHttpClient` to
check `GET /tasks` and a Ktor `MockEngine` to test JSON handling and recovery from errors.

Set up JDK 17 and the Android SDK. From the root of the Kore repository, run the first command to
open the desktop app. Close the window, then run the second command. The JVM tests check generated
intent dispatch without opening a window.

```sh
./gradlew -p site/tutorial/12-networking -Pkore.ios=false :app:run
./gradlew -p site/tutorial/12-networking -Pkore.ios=false :app:test
```

To regenerate the site’s test recording, run `npm run record -- 12-networking` from `site/`.
