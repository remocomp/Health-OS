package os.health.core.training

import java.math.BigDecimal
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class TrainingTest {
    @Test fun readsPastedProgram() {
        val d = ProgramText.parse("""
            אימון A
            סקוואט 3x8 90 ק"ג
            - Bench press 4 x 6-8 70kg
            Plank 3x60
            Workout B
            Deadlift 3×5 110 kg
            Pull ups 3x8
        """.trimIndent())
        assertEquals(listOf("סקוואט", "Bench press", "Plank"), d.a.map { it.name }, d.toString())
        assertEquals("6-8", d.a[1].reps); assertEquals("70", d.a[1].weightKg); assertEquals("4", d.a[1].sets)
        assertEquals(listOf("Deadlift", "Pull ups"), d.b.map { it.name })
        assertEquals("110", d.b[0].weightKg); assertEquals(null, d.b[1].weightKg)
    }

    @Test fun noHeadersGoesToA() {
        val d = ProgramText.parse("Squat 3x8 90kg\nRow 3x10")
        assertEquals(2, d.a.size); assertTrue(d.b.isEmpty())
    }

    private fun m(w: String?, r: Int?, rir: Int? = null) = Measure(w?.let(::BigDecimal), r, rir)

    @Test fun comparesOnlyWhatIsComparable() {
        assertEquals(Change(ChangeKind.WEIGHT, BigDecimal("10"), false), Compare.compare(m("90", 8), m("100", 8)))
        assertEquals(ChangeKind.REPS, Compare.compare(m("90", 8), m("90", 11)).kind)
        assertEquals(BigDecimal(3), Compare.compare(m("90", 8), m("90", 11)).delta)
        assertEquals(ChangeKind.BOTH_SHOWN, Compare.compare(m("90", 8), m("95", 10)).kind)
        assertEquals(ChangeKind.SAME, Compare.compare(m("90", 8), m("90.0", 8)).kind)
        assertEquals(ChangeKind.REPS, Compare.compare(m(null, 8), m(null, 12)).kind, "bodyweight exercises compare reps")
        assertEquals(ChangeKind.MISSING, Compare.compare(m("90", 8), null).kind)
        assertEquals(ChangeKind.MISSING, Compare.compare(m("90", null), m("95", 8)).kind)
        assertTrue(Compare.compare(m("90", 8, 3), m("100", 8, 0)).effortDiffers)
        assertFalse(Compare.compare(m("90", 8, 4), m("100", 8, 6)).effortDiffers, "4+ counts as 4")
        assertFalse(Compare.compare(m("90", 8, 2), m("100", 8, null)).effortDiffers)
    }

    @Test fun lastIncreaseAndWeeks() {
        val s = LocalDate.parse("2027-01-04")
        val h = listOf(s to BigDecimal("90"), s.plusDays(14) to BigDecimal("92.5"), s.plusDays(35) to BigDecimal("95"), s.plusDays(60) to BigDecimal("92.5"))
        assertEquals(s.plusDays(35), Progression.lastIncrease(h))
        assertEquals(6, Progression.week(s, s.plusDays(35)))
        assertEquals(null, Progression.lastIncrease(listOf(s to BigDecimal("90"))))
        assertEquals(BigDecimal("67.3"), Progression.mean(listOf("67.0", "67.4", "67.5").map(::BigDecimal)))
    }

    @Test fun readsAiJson() {
        val d = assertNotNull(TrainingJson.draft("```json\n{\"a\":[{\"name\":\"Squat\",\"sets\":\"3\",\"reps\":\"8\",\"weightKg\":null}],\"b\":[]}\n```"))
        assertEquals("Squat", d.a.single().name)
        val a = assertNotNull(TrainingJson.analysis("{\"top\":[{\"title\":\"t\",\"detail\":\"d\"}],\"details\":[{\"title\":\"x\",\"text\":\"y\"}],\"extra\":1}"))
        assertEquals("t", a.top.single().title)
        assertTrue(TrainingPrompt.analysis(true).contains("Never write a new program"))
    }
}
