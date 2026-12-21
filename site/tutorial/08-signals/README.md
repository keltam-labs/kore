# 08-signals

Click “Open sync”, “Reload tasks” and “Back to tasks”. The app reloads the current list. The test
supplies an extra task on reload and checks the navigation commands and the signal that triggers
`ReloadFromSignal`.

Set up JDK 17 and the Android SDK. From the root of the Kore repository, run the first command to
open the desktop app. Close the window, then run the second command. The JVM tests check generated
intent dispatch without opening a window.

```sh
./gradlew -p site/tutorial/08-signals -Pkore.ios=false :app:run
./gradlew -p site/tutorial/08-signals -Pkore.ios=false :app:test
```

To regenerate the site’s test recording, run `npm run record -- 08-signals` from `site/`.
