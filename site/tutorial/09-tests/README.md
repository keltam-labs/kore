# 09-tests

Run these commands from the Kore root directory with JDK 17 and the Android SDK configured.

```sh
./gradlew -p site/tutorial/09-tests -Pkore.ios=false :app:run
./gradlew -p site/tutorial/09-tests -Pkore.ios=false :app:test
```

The JVM tests exercise generated intent dispatch and Compose navigation without opening a window.
To export the recording for the site, run `npm run record -- 09-tests` from `site/`.
