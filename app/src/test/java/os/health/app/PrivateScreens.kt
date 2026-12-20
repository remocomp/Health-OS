package os.health.app

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import os.health.app.data.Repo
import os.health.app.importer.LabImporter
import os.health.app.importer.StageResult
import os.health.app.ui.HealthTheme
import os.health.app.ui.LabsOverview
import os.health.app.ui.SeriesDetail
import os.health.app.ui.buildVisitSummary
import os.health.app.vault.Vault
import java.io.File

/**
 * Local-only screenshots of a real import, for checking layout against real data. Skipped unless HOS_PRIVATE_IMPORT and
 * HOS_PRIVATE_SCREENS are set; images go to that folder, which must be outside the repository.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w400dp-h4200dp-xxhdpi")
class PrivateScreens {
    @get:Rule val compose = createComposeRule()

    @Test fun overview() {
        val path = System.getenv("HOS_PRIVATE_IMPORT"); val dir = System.getenv("HOS_PRIVATE_SCREENS")
        assumeTrue(path != null && dir != null && File(path).exists())
        val ctx = ApplicationProvider.getApplicationContext<android.app.Application>()
        val repo = Repo(Vault.forTest(ctx, File(ctx.cacheDir, "ps" + System.nanoTime())))
        val imp = LabImporter(repo.vault)
        val st = File(path!!).inputStream().use { imp.stageZip(it) } as StageResult.Staged
        imp.commit(st.batchId)
        repo.saveNote("CREA", "5 g creatine daily")
        val report = repo.insights()
        File(dir, "summary.txt").writeText(buildVisitSummary(repo, true))
        File(dir, "context.txt").writeText(repo.advisorContext())
        var which by androidx.compose.runtime.mutableStateOf(0)
        compose.setContent {
            HealthTheme(true) {
                Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                    when (which) {
                        0 -> LabsOverview(report, true, repo.reviewQueue().size, {}, {}, {}, {}, {})
                        else -> { val m = report.markers.first { it.noteKey == "CREA" }; SeriesDetail(m.analysis, true, {}, {}, insight = m) }
                    }
                }
            }
        }
        compose.onNode(androidx.compose.ui.test.isRoot()).captureRoboImage("$dir/overview.png")
        which = 1; compose.waitForIdle()
        compose.onNode(androidx.compose.ui.test.isRoot()).captureRoboImage("$dir/creatinine.png")
    }
}
