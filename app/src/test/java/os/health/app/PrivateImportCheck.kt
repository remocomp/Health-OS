package os.health.app

import androidx.test.core.app.ApplicationProvider
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import os.health.app.data.Repo
import os.health.app.importer.LabImporter
import os.health.app.importer.StageResult
import os.health.app.vault.Vault
import java.io.File

/**
 * Local-only check of a real import file. Runs only when HOS_PRIVATE_IMPORT points to a ZIP that
 * lives outside the repository; on CI and for everyone else it is skipped. Prints a summary only.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PrivateImportCheck {
    @Test fun dryRun() {
        val path = System.getenv("HOS_PRIVATE_IMPORT")
        assumeTrue(path != null && File(path).exists())
        val ctx = ApplicationProvider.getApplicationContext<android.app.Application>()
        val repo = Repo(Vault.forTest(ctx, File(ctx.cacheDir, "p" + System.nanoTime())))
        val imp = LabImporter(repo.vault)
        val out = StringBuilder()
        when (val r = File(path!!).inputStream().use { imp.stageZip(it) }) {
            is StageResult.Rejected -> out.appendLine("REJECTED: " + r.errors.joinToString("\n"))
            is StageResult.Staged -> {
                out.appendLine("SUMMARY " + r.summary)
                imp.commit(r.batchId)
                out.appendLine("REVIEW:")
                repo.reviewQueue().forEach { out.appendLine("  ${it.reviewState} | ${it.rawName} | ${it.rawValue} | ${it.unit} | ${it.issues}") }
                val rows = repo.db.labs().allResults()
                out.appendLine("UNMAPPED NAMES: " + rows.filter { it.analyteCode == null }.map { it.rawName + " [" + (it.specimen ?: "blood") + "]" }.distinct().sorted().joinToString("; "))
                out.appendLine("SERIES:")
                repo.analyses().sortedBy { it.series.displayName }.forEach { a ->
                    out.appendLine("  ${a.series.displayName} (${a.series.displayUnit}) n=${a.series.points.size} comparable=${a.comparableDraws} " +
                        a.series.points.joinToString(" ") { "${it.source.drawDate}=${it.displayValue ?: it.source.value.text}" })
                }
            }
        }
        File(System.getenv("HOS_PRIVATE_REPORT") ?: "/tmp/hos_private_report.txt").writeText(out.toString())
    }
}
