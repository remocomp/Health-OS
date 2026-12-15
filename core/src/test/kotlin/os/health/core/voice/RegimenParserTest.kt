package os.health.core.voice

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RegimenParserTest {
    private val now = ZonedDateTime.of(LocalDateTime.parse("2026-12-15T21:00"), ZoneId.of("Europe/Lisbon"))
    private fun regs(t: String) = EnglishParser.parse(t, now).events.filter { it.kind == EventKind.REGIMEN }.map { it.payload - "_text" }

    @Test fun listOfCurrentSupplements() {
        val r = regs("I take magnesium glycinate 400 mg every night, vitamin D 2000 IU in the morning and omega 3 two capsules daily")
        assertEquals(3, r.size)
        assertEquals(mapOf("action" to "REPORTED", "name" to "magnesium glycinate", "amount" to "400", "unit" to "mg", "schedule" to "every night", "kind" to "SUPPLEMENT"), r[0])
        assertEquals("vitamin d", r[1]["name"]); assertEquals("2000", r[1]["amount"]); assertEquals("IU", r[1]["unit"]); assertEquals("in the morning", r[1]["schedule"])
        assertEquals("omega 3", r[2]["name"]); assertEquals("2", r[2]["amount"]); assertEquals("capsules", r[2]["unit"]); assertEquals("daily", r[2]["schedule"])
    }

    @Test fun doseBeforeName() {
        val r = regs("I'm taking 5 grams of creatine a day").single()
        assertEquals("creatine", r["name"]); assertEquals("5", r["amount"]); assertEquals("g", r["unit"])
    }

    @Test fun startedWithDate() {
        val e = EnglishParser.parse("I started ashwagandha 600 mg yesterday", now).events.single()
        assertEquals("START", e.payload["action"]); assertEquals("ashwagandha", e.payload["name"])
        assertEquals(LocalDate.parse("2026-12-14"), e.time.at!!.toLocalDate())
    }

    @Test fun stoppedWithReasonKeepsAdverseReport() {
        val ev = EnglishParser.parse("I stopped zinc because of nausea", now).events
        val r = ev.single { it.kind == EventKind.REGIMEN }
        assertEquals("STOP", r.payload["action"]); assertEquals("zinc", r.payload["name"]); assertEquals("nausea", r.payload["reason"])
        assertTrue(ev.any { it.kind == EventKind.SYMPTOM })
    }

    @Test fun changeNeedsConfirmation() {
        val e = EnglishParser.parse("I increased vitamin D to 4000 IU", now).events.single()
        assertEquals("CHANGE", e.payload["action"]); assertEquals("vitamin d", e.payload["name"]); assertEquals("4000", e.payload["amount"])
        assertEquals(ConfirmReason.MEDICATION_CHANGE, e.confirm)
    }

    @Test fun nameWithoutDoseIsKeptIncomplete() {
        val r = regs("I take fish oil every morning").single()
        assertEquals("fish oil", r["name"]); assertNull(r["amount"]); assertEquals("every morning", r["schedule"])
    }

    @Test fun medicationWordSetsKind() {
        assertEquals("MEDICATION", regs("I started the prescribed medication levothyroxine 50 mcg every morning").single()["kind"])
    }

    @Test fun singleIntakeAndCaffeineAreNotRegimens() {
        assertTrue(regs("I took 2 capsules of magnesium").isEmpty())
        assertTrue(regs("I stopped coffee a week ago").isEmpty())
        assertTrue(regs("maybe I'll stop coffee tomorrow").isEmpty())
    }
}

class ParserRobustnessTest {
    private val now = ZonedDateTime.of(LocalDateTime.parse("2026-12-15T21:00"), ZoneId.of("Europe/Lisbon"))

    /** Long, messy dictation must parse quickly and never throw. */
    @Test fun longRealisticDictation() {
        val texts = listOf(
            "So currently I'm taking magnesium glycinate 400 milligrams every night before bed, vitamin D3 2000 IU every morning with breakfast, " +
                "omega 3 fish oil two softgels a day, creatine monohydrate 5 grams a day after training, zinc 15 mg every other day, " +
                "ashwagandha 600 mg in the evening, a multivitamin once a day and probiotics on an empty stomach in the morning and also vitamin C 500 mg twice a day",
            "um I take uh magnesium and uh vitamin D and um omega three and creatine and um zinc",
            "I take " + "magnesium ".repeat(200),
            "My current supplements are magnesium, vitamin D, omega 3, creatine, zinc, ashwagandha, multivitamin, probiotics, vitamin C, B12, iron, curcumin, CoQ10",
        )
        for (t in texts) {
            val t0 = System.nanoTime()
            EnglishParser.parse(t, now)
            val ms = (System.nanoTime() - t0) / 1_000_000
            assertTrue(ms < 1500, "took $ms ms: ${t.take(40)}")
        }
    }
}
