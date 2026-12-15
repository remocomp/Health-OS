package os.health.app

import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Launches the real activity on a fresh install and checks it gets past the loading spinner. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w400dp-h860dp-xxhdpi")
class StartupTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    @Test fun freshInstallShowsWelcome() {
        compose.waitUntil(30_000) { compose.onAllNodes(androidx.compose.ui.test.hasText("התחלה בעברית")).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("התחלה בעברית").assertExists()
        compose.onNode(androidx.compose.ui.test.isRoot()).captureRoboImage(System.getProperty("user.dir") + "/build/screens/00_startup.png")
    }

    @Test fun backgroundStateChangesReachTheScreen() {
        compose.waitUntil(30_000) { compose.onAllNodes(androidx.compose.ui.test.hasText("התחלה בעברית")).fetchSemanticsNodes().isNotEmpty() }
        val model = androidx.lifecycle.ViewModelProvider(compose.activity)[os.health.app.ui.AppModel::class.java]
        Thread { model.message = "background check" }.apply { start(); join() }
        compose.waitUntil(30_000) { compose.onAllNodes(androidx.compose.ui.test.hasText("background check")).fetchSemanticsNodes().isNotEmpty() }
    }
}
