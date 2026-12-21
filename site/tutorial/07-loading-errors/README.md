# 07-loading-errors

The app loads tasks from memory. To exercise the error path, the test delays the first response,
simulates a failure and retries. It checks the loading flag, the `Failure` substate and the list after
the retry.

Set up JDK 17 and the Android SDK. From the root of the Kore repository, run the first command to
open the desktop app. Close the window, then run the second command. The JVM tests check generated
intent dispatch without opening a window.

```sh
./gradlew -p site/tutorial/07-loading-errors -Pkore.ios=false :app:run
./gradlew -p site/tutorial/07-loading-errors -Pkore.ios=false :app:test
```

To regenerate the site’s test recording, run `npm run record -- 07-loading-errors` from `site/`.
