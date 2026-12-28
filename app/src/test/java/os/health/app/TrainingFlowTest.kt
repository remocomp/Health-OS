package os.health.app

import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import os.health.app.data.Repo
import os.health.app.data.TrainingMeasureEntity
import os.health.app.vault.Vault
import os.health.core.training.ChangeKind
import os.health.core.training.ProgramText
import java.io.File
import java.time.LocalDate

/** Synthetic program and measurements only. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class TrainingFlowTest {
    private val ctx = ApplicationProvider.getApplicationContext<android.app.Application>()

    @Test fun wholeProgramCycle() {
        val repo = Repo(Vault.forTest(ctx, File(ctx.cacheDir, "t" + System.nanoTime())))
        val tr = repo.training
        val start = LocalDate.now().minusMonths(3).minusDays(1)
        val draft = ProgramText.parse("Workout A\nSquat 3x8 90kg\nBench press 3x8 70kg\nWorkout B\nDeadlift 3x6 110kg\nPull ups 3x8")
        val pid = tr.saveProgram(draft, start, "pasted")
        val p = tr.active()!!
        assertEquals(start.plusMonths(3).toString(), p.endDate)
        val ex = repo.db.training().exercises(pid)
        assertEquals(listOf("A", "A", "B", "B"), ex.map { it.day })

        val squat = ex.first { it.name == "Squat" }
        tr.updateWeight(squat.id, "95")
        tr.updateWeight(squat.id, "95")        // no change, no new history row
        assertEquals(2, repo.db.training().weights(squat.id).size)
        assertEquals("95", repo.db.training().exercise(squat.id)!!.weightKg)

        val (cs, _) = tr.checkpoint(pid, "START")
        tr.saveCheckpoint(cs.copy(bodyWeights = "67.0,67.4,67.5", bodyFatPct = "15", waistCm = "80"), listOf(
            TrainingMeasureEntity("", "", "", squat.id, "90", 8, 2),
            TrainingMeasureEntity("", "", "", ex.first { it.name == "Bench press" }.id, "70", 8, 2),
            TrainingMeasureEntity("", "", "", ex.first { it.name == "Pull ups" }.id, null, 8, null)))
        val (ce, _) = tr.checkpoint(pid, "END")
        tr.saveCheckpoint(ce.copy(bodyWeights = "68.2", waistCm = "79"), listOf(
            TrainingMeasureEntity("", "", "", squat.id, "100", 8, 2),
            TrainingMeasureEntity("", "", "", ex.first { it.name == "Bench press" }.id, "75", 10, 2),
            TrainingMeasureEntity("", "", "", ex.first { it.name == "Pull ups" }.id, null, 11, null)))
        assertEquals("ENDED", repo.db.training().program(pid)!!.status)

        val v = tr.view(pid)!!
        val byName = v.rows.associateBy { it.e.name }
        assertEquals(ChangeKind.WEIGHT, byName.getValue("Squat").change.kind)
        assertEquals(ChangeKind.BOTH_SHOWN, byName.getValue("Bench press").change.kind)
        assertEquals(ChangeKind.REPS, byName.getValue("Pull ups").change.kind)
        assertEquals(ChangeKind.MISSING, byName.getValue("Deadlift").change.kind)
        assertEquals(LocalDate.now(), byName.getValue("Squat").lastIncrease)

        tr.logPain(pid, "Bench press", "PAIN", "elbow", "sharp at lockout")
        val pain = tr.pain(pid).single()
        assertEquals("elbow", pain.location)
        assertTrue(repo.timeline().any { it.kind == "SYMPTOM" && it.detail.contains("Bench press") })
        assertTrue(repo.timeline().any { it.kind == "TRAINING_PROGRAM" })

        val photo = byteArrayOf(1, 2, 3, 4)
        val sid = tr.savePhoto(photo, "image/jpeg", null)
        assertTrue(tr.photo(sid)!!.contentEquals(photo))
        val sid2 = tr.savePhoto(byteArrayOf(9), "image/jpeg", sid)
        assertNull(tr.photo(sid)); assertNotNull(tr.photo(sid2))

        val facts = tr.endFacts(pid)
        assertTrue(facts, facts.contains("Squat: start 90x8, end 100x8: 10 kg"))
        assertTrue(facts, facts.contains("weight 67.3 kg"))
        assertTrue(repo.advisorContext().contains("# GYM TRAINING"))
        assertTrue(tr.analysisContext(pid).contains("Workout A:\n- Squat: 3 sets, 8 reps, 95 kg"))

        // Replacing keeps the old program in the history.
        tr.saveProgram(ProgramText.parse("Workout A\nLunge 3x10"), LocalDate.now(), null)
        assertEquals(2, tr.programs().size)
        assertEquals("Lunge", repo.db.training().exercises(tr.active()!!.id).single().name)
    }
}
