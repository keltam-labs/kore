# 06-substates

Click “Edit” to open the form or “Delete” to open the confirmation dialog. The test switches tasks
in the form, checks the list after saving and deleting, and verifies that the `Notice` substate
is cleared after three seconds of virtual time.

Set up JDK 17 and the Android SDK. From the root of the Kore repository, run the first command to
open the desktop app. Close the window, then run the second command. The JVM tests check generated
intent dispatch without opening a window.

```sh
./gradlew -p site/tutorial/06-substates -Pkore.ios=false :app:run
./gradlew -p site/tutorial/06-substates -Pkore.ios=false :app:test
```

To regenerate the site’s test recording, run `npm run record -- 06-substates` from `site/`.
