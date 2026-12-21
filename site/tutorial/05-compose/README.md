# 05-compose

Type a title and click “Add”. Start typing the next title without clicking the field. If the text
appears, the field has regained focus. The JVM test checks the state and the `FocusDraft` effect.

Set up JDK 17 and the Android SDK. From the root of the Kore repository, run the first command to
open the desktop app. Close the window, then run the second command. The JVM tests check generated
intent dispatch without opening a window.

```sh
./gradlew -p site/tutorial/05-compose -Pkore.ios=false :app:run
./gradlew -p site/tutorial/05-compose -Pkore.ios=false :app:test
```

To regenerate the site’s test recording, run `npm run record -- 05-compose` from `site/`.
