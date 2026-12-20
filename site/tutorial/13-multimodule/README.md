# 13-multimodule

`:network` registers the Ktor client. `:tasks` declares the HTTP data source and
mappers. `:app` discovers the modules at compile time.

Run these commands from the Kore root directory with JDK 17 and the Android SDK configured.

```sh
./gradlew -p site/tutorial/13-multimodule -Pkore.ios=false :app:run
./gradlew -p site/tutorial/13-multimodule -Pkore.ios=false :app:test :tasks:test
```

The JVM tests exercise generated intent dispatch without opening a window.
To export the recording for the site, run `npm run record -- 13-multimodule` from `site/`.
