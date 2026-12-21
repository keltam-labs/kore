# 09-tests

`SnackbarTest` uses virtual time to check the focus effect and the three-second timeout.
`TasksScreenTest` clicks “Open sync” in Compose and checks that “Reload tasks” appears.

Set up JDK 17 and the Android SDK. From the root of the Kore repository, run the first command to
open the desktop app. Close the window, then run the second command. The JVM tests check generated
intent dispatch without opening a window.

```sh
./gradlew -p site/tutorial/09-tests -Pkore.ios=false :app:run
./gradlew -p site/tutorial/09-tests -Pkore.ios=false :app:test
```

To regenerate the site’s test recording, run `npm run record -- 09-tests` from `site/`.
