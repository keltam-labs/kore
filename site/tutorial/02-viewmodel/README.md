# 02-viewmodel

Open the window to see “Buy bread” and “Water the plants”. The test dispatches `Init` and checks both
labels and their IDs.

Set up JDK 17 and the Android SDK. From the root of the Kore repository, run the first command to
open the desktop app. Close the window, then run the second command. The JVM tests check generated
intent dispatch without opening a window.

```sh
./gradlew -p site/tutorial/02-viewmodel -Pkore.ios=false :app:run
./gradlew -p site/tutorial/02-viewmodel -Pkore.ios=false :app:test
```

To regenerate the site’s test recording, run `npm run record -- 02-viewmodel` from `site/`.
