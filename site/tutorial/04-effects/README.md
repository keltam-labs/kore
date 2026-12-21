# 04-effects

The view model emits `FocusDraft` after adding a task. The screen consumes the effect without moving
focus. The test checks that each valid task produces one effect and an empty draft produces none.

Set up JDK 17 and the Android SDK. From the root of the Kore repository, run the first command to
open the desktop app. Close the window, then run the second command. The JVM tests check generated
intent dispatch without opening a window.

```sh
./gradlew -p site/tutorial/04-effects -Pkore.ios=false :app:run
./gradlew -p site/tutorial/04-effects -Pkore.ios=false :app:test
```

To regenerate the site’s test recording, run `npm run record -- 04-effects` from `site/`.
