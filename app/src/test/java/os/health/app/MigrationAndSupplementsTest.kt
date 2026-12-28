package os.health.app

import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import os.health.app.data.HealthDb
import os.health.app.data.MIGRATIONS
import os.health.app.data.Repo
import os.health.app.vault.Vault
import os.health.core.voice.EnglishParser
import java.io.File
import java.time.ZoneId
import java.time.ZonedDateTime

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MigrationAndSupplementsTest {
    private val ctx = ApplicationProvider.getApplicationContext<android.app.Application>()

    /** A database created by version 0.2.x keeps every row after the upgrade. */
    @Test fun upgradeFromV1KeepsData() {
        val f = ctx.getDatabasePath("mig-test.db").apply { parentFile?.mkdirs(); delete() }
        SQLiteDatabase.openOrCreateDatabase(f, null).use { db ->
            javaClass.getResourceAsStream("/schema/v1.sql")!!.bufferedReader().readLines().filter { it.isNotBlank() }.forEach(db::execSQL)
            db.execSQL("INSERT INTO care_item VALUES('c1','v','Dentist','USER_SCHEDULE','', '2027-06-01', NULL, NULL, 0, 1, NULL, 0, 'Europe/Lisbon', 1, 1)")
            db.version = 1
        }
        val room = Room.databaseBuilder(ctx, HealthDb::class.java, "mig-test.db").addMigrations(*MIGRATIONS).allowMainThreadQueries().build()
        assertEquals("Dentist", room.care().item("c1")!!.title)
        assertEquals(0, room.regimens().all().size)
        assertEquals(0, room.observations().count())
        assertEquals(0, room.notes().all().size)
        room.notes().upsert(os.health.app.data.MarkerNoteEntity("CREA", "v", "5 g creatine", 1L))
        assertEquals("5 g creatine", room.notes().all().single().text)
        assertEquals(0, room.advisor().reports().size)
        room.advisor().putSetting(os.health.app.data.SettingEntity("advisor.consent", "v", "1", 1L))
        assertEquals("1", room.advisor().setting("advisor.consent")?.value)
        assertEquals(0, room.training().programs().size)
        room.close()
    }

    @Test fun voiceListBecomesSupplementsAndUndoRestores() {
        val repo = Repo(Vault.forTest(ctx, File(ctx.cacheDir, "r" + System.nanoTime())))
        val now = ZonedDateTime.of(2026, 12, 15, 21, 0, 0, 0, ZoneId.of("Europe/Lisbon"))
        fun say(t: String) = repo.saveCapture(t, EnglishParser.parse(t, now), now, "typed", "en")
        say("I take magnesium glycinate 400 mg every night, vitamin D 2000 IU in the morning and omega 3 two capsules daily")
        assertEquals(listOf("magnesium glycinate", "omega 3", "vitamin d"), repo.activeRegimens().map { it.name })

        val s = say("I stopped omega 3 because of reflux")
        assertEquals(listOf("magnesium glycinate", "vitamin d"), repo.activeRegimens().map { it.name })
        assertEquals("reflux", repo.stoppedRegimens().single().stopReason)
        repo.undoCapture(s)
        assertEquals(3, repo.activeRegimens().size)

        say("I increased vitamin D to 4000 IU")
        assertEquals("2000", repo.activeRegimens().single { it.name == "vitamin d" }.amount) // waits for confirmation
        val pending = repo.pendingRegimenChanges().single()
        repo.applyRegimenChange(pending.id)
        assertEquals("4000", repo.activeRegimens().single { it.name == "vitamin d" }.amount)
        assertTrue(repo.pendingRegimenChanges().isEmpty())
        // History is kept: the 2000 IU revision still exists, superseded.
        assertTrue(repo.regimens().any { it.name == "vitamin d" && it.amount == "2000" && it.status == "SUPERSEDED" })
    }

    @Test fun notesAndRegimensReachInsights() {
        val repo = Repo(Vault.forTest(ctx, File(ctx.cacheDir, "n" + System.nanoTime())))
        repo.saveNote("CREA", "  5 g creatine daily ")
        assertEquals(mapOf("CREA" to "5 g creatine daily"), repo.notes())
        repo.saveNote("CREA", " ")
        assertTrue(repo.notes().isEmpty())
        assertTrue(repo.insights().markers.isEmpty())
    }

    @Test fun advisorContextAndExperiments() {
        val repo = Repo(Vault.forTest(ctx, File(ctx.cacheDir, "a" + System.nanoTime())))
        val imp = os.health.app.importer.LabImporter(repo.vault)
        val st = imp.stageZip(javaClass.getResourceAsStream("/synthetic/HealthOS_Import_synthetic.zip")!!) as os.health.app.importer.StageResult.Staged
        imp.commit(st.batchId)
        repo.saveAdvisorProfile(os.health.core.advisor.AdvisorProfile(birthYear = 1990, training = "weights"))
        val c = repo.advisorContext()
        assertTrue(c, c.contains("age about"))
        assertTrue(c, c.contains("LDL cholesterol [LDL]"))
        assertTrue(c, c.contains("No watch data in the last 90 days."))
        val id = repo.startExperiment("Less saturated fat", "cut butter", "LDL", 12, false)
        val e = repo.experiments().single()
        assertEquals(id, e.e.id); assertEquals("LDL", e.e.markerKey); assertTrue(e.e.baseline, e.e.baseline!!.startsWith("118"))
        assertTrue(repo.db.care().all().any { it.title.contains("Less saturated fat") })
        repo.endExperiment(id, "DONE", "worked")
        assertEquals("DONE", repo.experiments().single().e.status)
        val rid = repo.saveAdvisorReport("ASK", "gemini", "m", "q?", "answer", c.length)
        assertEquals("answer", repo.advisorReport(rid)!!.body)
    }
}
