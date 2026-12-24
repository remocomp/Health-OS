package os.health.core.advisor

import os.health.core.insights.Insights
import os.health.core.labs.Analytes
import os.health.core.labs.DatePrecision
import os.health.core.labs.LabPoint
import os.health.core.labs.LabValue
import os.health.core.labs.NumberReader
import os.health.core.labs.ParsedNumber
import os.health.core.labs.SeriesAnalyzer
import os.health.core.labs.SeriesBuilder
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Synthetic data only. */
class AdvisorTest {
    private val today = LocalDate.parse("2026-12-20")

    private fun pt(id: String, name: String, raw: String, unit: String, date: String, ref: String? = null): LabPoint {
        val p = NumberReader.read(raw) as ParsedNumber.Ok
        return LabPoint(id, name, Analytes.match(name)?.code, LocalDate.parse(date), DatePrecision.DAY, LabValue(p.qualifier, p.value, raw), unit, null, null, "Lab", ref)
    }

    private fun input(wear: List<WearableDay> = emptyList()): AdvisorInput {
        val pts = listOf(
            pt("1", "Creatinina", "1,05", "mg/dL", "2022-10-28", "0,60 - 1,20"),
            pt("2", "Creatinina", "1,23", "mg/dL", "2025-05-29", "0,60 - 1,20"),
            pt("3", "Creatinina", "1,26", "mg/dL", "2026-01-29", "0,60 - 1,20"),
            pt("4", "Vitamina B12", "1492", "pg/mL", "2026-01-29", "197 - 771"),
        )
        val report = Insights.build(SeriesBuilder.build(pts).map { SeriesAnalyzer.analyze(it) }, emptyList(), mapOf("CREA" to "5 g creatine"), today, 2)
        return AdvisorInput(
            AdvisorProfile(birthYear = 1980, sex = "male", heightCm = 175, weightKg = 70.0, training = "weights 3x/week"),
            report,
            listOf(AdvisorRegimen("Creatine", "SUPPLEMENT", "5", "g", "daily", "2023-01-01", null, "training", true),
                AdvisorRegimen("Iron", "SUPPLEMENT", null, null, null, null, "2024-02-01", null, false)),
            wear, listOf(UserReport(today.minusDays(3), "SYMPTOM", "headache")), emptyList(), null, null, today)
    }

    @Test fun contextCarriesNumbersFlagsAndNotes() {
        val c = AdvisorContext.build(input())
        assertTrue(c.contains("age about 46"), c)
        assertTrue(c.contains("ACTIVE Creatine (supplement) 5 g daily for: training since 2023-01-01"), c)
        assertTrue(c.contains("STOPPED Iron"), c)
        assertTrue(c.contains("Creatinine [CREA] (mg/dL): 2022-10-28 1.05; 2025-05-29 1.23; 2026-01-29 1.26"), c)
        assertTrue(c.contains("LATEST OUT OF RANGE HIGH"), c)
        assertTrue(c.contains("consistent change up 20% over 3 tests"), c)
        assertTrue(c.contains("person's note: 5 g creatine"), c)
        assertTrue(c.contains("No watch data in the last 90 days."), c)
        assertTrue(c.contains("SYMPTOM: headache"), c)
    }

    @Test fun wearableSummaryIgnoresMissingDays() {
        val days = (0 until 90).map { d ->
            val date = today.minusDays(d.toLong())
            if (d % 3 == 0) WearableDay(date, null, null, null, null, null, null, null)
            else WearableDay(date, 420, if (d < 30) 50 else 55, 60, 9000, null, null, null)
        }
        val w = AdvisorContext.wearable(days, today)
        assertTrue(w.contains("Sleep (hours): data on 60/90 days; last 30 days avg 7.0"), w)
        assertTrue(w.contains("Resting heart rate (bpm): data on 60/90 days; last 30 days avg 50 (n=20); days 31-90 avg 55 (n=40)"), w)
        assertTrue(w.contains("Exercise (minutes per day with exercise): no data"), w)
    }

    @Test fun repliesAreReadThroughFencesAndSorted() {
        val text = "Here you go:\n```json\n" +
            """{"summary":"ok","findings":[{"title":"b","priority":"low"},{"title":"a","priority":"high"}],
 "supplements":[{"name":"Creatine","verdict":"keep","reason":"r"}],"experiments":[{"title":"t","marker":"APOB","weeks":"12"}],
 "unknown": 1}""" + "\n```"
        val r = assertNotNull(AdvisorReplies.parse(text))
        assertEquals(listOf("a", "b"), r.findings.map { it.title })
        assertEquals("keep", r.supplements.single().verdict)
        assertEquals(12, r.experiments.single().weeks)
        assertNull(AdvisorReplies.parse("no json here"))
        assertEquals(r, AdvisorReplies.parse(AdvisorReplies.encode(r)))
    }

    @Test fun promptsAskForJsonOnlyInTheReview() {
        assertTrue(AdvisorPrompt.review(true).contains("ONE JSON object only"))
        assertTrue(AdvisorPrompt.review(true).contains("Write in Hebrew"))
        assertFalse(AdvisorPrompt.ask(false).contains("JSON object only"))
        assertFalse(AdvisorPrompt.ask(false).contains("\$LANG"))
    }

    @Test fun picksAFlashModelForGemini() {
        val names = listOf("models/gemini-2.5-flash", "models/gemini-3-flash", "models/gemini-3-flash-preview", "models/gemini-3.1-flash-lite",
            "models/gemini-3-pro-image-preview", "models/text-embedding-004", "models/gemini-2.5-pro")
        assertEquals("models/gemini-3-flash", ModelPicker.pick("gemini", names))
        assertEquals(listOf("models/gemini-3-flash", "models/gemini-2.5-flash", "models/gemini-3-flash-preview", "models/gemini-2.5-pro", "models/gemini-3.1-flash-lite"),
            ModelPicker.ranked("gemini", names))
        assertEquals("claude-sonnet-5-5", ModelPicker.pick("anthropic", listOf("claude-haiku-5-5", "claude-sonnet-5-5", "claude-sonnet-4-5")))
    }
}
