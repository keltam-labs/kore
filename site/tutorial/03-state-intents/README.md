# 03-state-intents

Type a title and click “Add”. The test checks that typing changes only the draft and that adding the
task appends it to the list and clears the field.

Set up JDK 17 and the Android SDK. From the root of the Kore repository, run the first command to
open the desktop app. Close the window, then run the second command. The JVM tests check generated
intent dispatch without opening a window.

```sh
./gradlew -p site/tutorial/03-state-intents -Pkore.ios=false :app:run
./gradlew -p site/tutorial/03-state-intents -Pkore.ios=false :app:test
```

To regenerate the site’s test recording, run `npm run record -- 03-state-intents` from `site/`.
