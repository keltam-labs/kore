package tutorial.tasks

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.test.waitUntilExactlyOneExists
import org.koin.core.context.stopKoin
import tutorial.startKore
import kotlin.test.AfterTest
import kotlin.test.Test

@OptIn(ExperimentalTestApi::class)
class TasksScreenTest {
    @AfterTest
    fun tearDown() {
        stopKoin()
    }

    @Test
    fun `openingSyncFromTasksShowsReloadButton`() = runComposeUiTest {
        startKore()
        setContent {
            TasksApp()
        }

        onNodeWithTag(testTag = TasksTags.REFRESH).performClick()

        waitUntilExactlyOneExists(
            matcher = hasText(text = "Reload tasks"),
            timeoutMillis = 5_000,
        )
        onNodeWithText(text = "Reload tasks").assertIsDisplayed()
    }
}
