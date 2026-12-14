package os.health.app

import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import os.health.app.data.Repo
import os.health.app.data.RowDecision
import os.health.app.importer.LabImporter
import os.health.app.importer.StageResult
import os.health.app.vault.Vault
import os.health.core.voice.EnglishParser
import java.io.File
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ImportFlowTest {
    private val ctx = ApplicationProvider.getApplicationContext<android.app.Application>()
    private fun zip() = javaClass.getResourceAsStream("/synthetic/HealthOS_Import_synthetic.zip")!!
    private fun newRepo() = Repo(Vault.forTest(ctx, File(ctx.cacheDir, "v" + System.nanoTime())))

    @Test fun importReviewTrendAndIdempotency() {
        val repo = newRepo()
        val imp = LabImporter(repo.vault)
        val staged = imp.stageZip(zip()) as StageResult.Staged
        val s = staged.summary
        assertEquals(3, s.completed); assertEquals(21, s.results); assertEquals(1, s.needsReview); assertEquals(20, s.reliable)
        assertEquals("2025-03-10", s.firstDate); assertEquals("2026-02-20", s.lastDate)
        // Nothing is analysed before commit.
        assertTrue(repo.analyses().isEmpty())
        imp.commit(staged.batchId)

        val ldl = repo.analyses().single { it.series.analyte?.code == "LDL" }
        assertEquals(3, ldl.comparableDraws)
        assertEquals(3, ldl.series.points.size)
        assertNull(ldl.trend) // no validated rule ships
        assertEquals("-10", ldl.difference!!.absolute.stripTrailingZeros().toPlainString())

        val ferritin = repo.analyses().single { it.series.analyte?.code == "FERRITIN" }
        assertNull(ferritin.series.points.last().displayValue) // "<5" is never plotted as 5

        // The ambiguous HbA1c row waits for review beside its source, then is resolved.
        val pending = repo.reviewQueue().single()
        assertEquals("HbA1c", pending.rawName)
        assertTrue(repo.analyses().none { a -> a.series.points.any { it.source.rawName == "HbA1c" } })
        repo.resolve(pending.id, RowDecision.Accept("5.4", "=", "%"))
        assertTrue(repo.reviewQueue().isEmpty())
        val hba1c = repo.analyses().single { it.series.analyte?.code == "HBA1C" }
        assertEquals(2, hba1c.series.points.size)

        // Importing the same file again adds nothing.
        val again = imp.stageZip(zip()) as StageResult.Staged
        assertEquals(3, again.summary.duplicateDocuments); assertEquals(0, again.summary.results)
    }

    @Test fun jsonOnlyReimportDoesNotDoubleCount() {
        val repo = newRepo()
        val imp = LabImporter(repo.vault)
        val json = javaClass.getResourceAsStream("/synthetic/HealthOS_Import.json")!!.readBytes().decodeToString()
        val a = imp.stageJson(json) as StageResult.Staged
        assertEquals(3, a.summary.pendingOriginals)
        imp.commit(a.batchId)
        val b = imp.stageJson(json) as StageResult.Staged
        assertEquals(0, b.summary.results); assertEquals(21, b.summary.duplicateRows) // includes the row still under review
        imp.rollback(b.batchId)
        assertEquals(20, repo.verifiedPoints().size)
    }

    @Test fun conflictingValueIsKeptAndFlagged() {
        val repo = newRepo()
        val imp = LabImporter(repo.vault)
        val base = javaClass.getResourceAsStream("/synthetic/HealthOS_Import.json")!!.readBytes().decodeToString()
        imp.commit((imp.stageJson(base) as StageResult.Staged).batchId)
        val revised = """{"schemaVersion":1,"documents":[{"id":"rev","collectedOn":"2025-09-18","datePrecision":"day",
            "results":[{"page":1,"rawRow":"LDL cholesterol 131 mg/dL","rawName":"LDL cholesterol","rawValue":"131","decimalValue":"131","unit":"mg/dL"}]}]}"""
        val st = imp.stageJson(revised) as StageResult.Staged
        assertEquals(1, st.summary.conflicts)
        imp.commit(st.batchId)
        assertTrue(repo.reviewQueue().any { it.reviewState == "CONFLICT" })
    }

    @Test fun unsafeArchivesAreRejected() {
        val repo = newRepo()
        val bos = java.io.ByteArrayOutputStream()
        java.util.zip.ZipOutputStream(bos).use { z -> z.putNextEntry(java.util.zip.ZipEntry("../evil.pdf")); z.write(1); z.closeEntry() }
        val r = LabImporter(repo.vault).stageZip(bos.toByteArray().inputStream())
        assertTrue(r is StageResult.Rejected)
        val bomb = java.io.ByteArrayOutputStream()
        java.util.zip.ZipOutputStream(bomb).use { z -> z.putNextEntry(java.util.zip.ZipEntry("big.pdf")); val zeros = ByteArray(1 shl 20); repeat(45) { z.write(zeros) }; z.closeEntry() }
        assertTrue(LabImporter(repo.vault).stageZip(bomb.toByteArray().inputStream()) is StageResult.Rejected)
    }

    @Test fun voiceCaptureFollowUpAndUndo() {
        val repo = newRepo()
        val now = ZonedDateTime.of(2026, 12, 14, 10, 0, 0, 0, ZoneId.of("Europe/Lisbon"))
        val text = "I was at the hygienist today, come back in six months"
        val saved = repo.saveCapture(text, EnglishParser.parse(text, now), now, "typed", "en")
        val care = repo.db.care().item(saved.careItemId!!)!!
        assertEquals(LocalDate.of(2027, 6, 14).toString(), care.due)
        assertTrue(care.approved)
        repo.undoCapture(saved)
        assertTrue(repo.db.events().allEvents().all { it.deleted })
        assertNull(repo.db.care().item(saved.careItemId!!))
        assertEquals(text, repo.db.events().transcript(saved.sourceId)!!.original) // transcript kept
    }
}
