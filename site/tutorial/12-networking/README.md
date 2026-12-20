# 12-networking

The project registers the Ktor client with `@HttpClientInstance` and generates the
`TasksRemoteDS` implementation. The app runs against a local server.
The tests verify the HTTP contract with `fakeHttpClient`.

Run these commands from the Kore root directory with JDK 17 and the Android SDK configured.

```sh
./gradlew -p site/tutorial/12-networking -Pkore.ios=false :app:run
./gradlew -p site/tutorial/12-networking -Pkore.ios=false :app:test
```

The JVM tests exercise generated intent dispatch without opening a window.
To export the recording for the site, run `npm run record -- 12-networking` from `site/`.
