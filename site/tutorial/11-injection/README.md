# 11-injection

`InjectionTest` checks that Koin creates distinct `TitlePolicy` instances for the `task-title` qualifier
and that data sources share a single `TaskStore`. It adds a task and reloads the list.

Set up JDK 17 and the Android SDK. From the root of the Kore repository, run the first command to
open the desktop app. Close the window, then run the second command. The JVM tests check generated
intent dispatch without opening a window.

```sh
./gradlew -p site/tutorial/11-injection -Pkore.ios=false :app:run
./gradlew -p site/tutorial/11-injection -Pkore.ios=false :app:test
```

To regenerate the site’s test recording, run `npm run record -- 11-injection` from `site/`.
