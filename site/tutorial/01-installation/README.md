# 01-installation

When the window opens, `OnInit` dispatches `Init`. The test checks that `ready` changes from `false` to
`true` while the task list stays empty.

Set up JDK 17 and the Android SDK. From the root of the Kore repository, run the first command to
open the desktop app. Close the window, then run the second command. The JVM tests check generated
intent dispatch without opening a window.

```sh
./gradlew -p site/tutorial/01-installation -Pkore.ios=false :app:run
./gradlew -p site/tutorial/01-installation -Pkore.ios=false :app:test
```

To regenerate the site’s test recording, run `npm run record -- 01-installation` from `site/`.
