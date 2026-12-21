# 10-layers

The app stores tasks in memory. The tests use Mokkery to control `TasksRepository` responses and
exercise the real `TasksViewModel` and `SaveTaskUC` when adding and editing tasks.

Set up JDK 17 and the Android SDK. From the root of the Kore repository, run the first command to
open the desktop app. Close the window, then run the second command. The JVM tests check generated
intent dispatch without opening a window.

```sh
./gradlew -p site/tutorial/10-layers -Pkore.ios=false :app:run
./gradlew -p site/tutorial/10-layers -Pkore.ios=false :app:test
```

To regenerate the site’s test recording, run `npm run record -- 10-layers` from `site/`.
