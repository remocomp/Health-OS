package os.health.core.insights

import os.health.core.labs.Analytes
import os.health.core.labs.DatePrecision
import os.health.core.labs.LabPoint
import os.health.core.labs.LabValue
import os.health.core.labs.NumberReader
import os.health.core.labs.ParsedNumber
import os.health.core.labs.SeriesAnalyzer
import os.health.core.labs.SeriesBuilder
import java.math.BigDecimal
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Synthetic values only. */
class InsightsTest {
    private val dates = listOf("2017-07-02", "2019-01-06", "2021-02-28", "2022-10-28", "2025-05-29", "2026-01-29").map(LocalDate::parse)

    private fun pt(id: String, name: String, raw: String, unit: String?, date: LocalDate, ref: String? = null, specimen: String? = null): LabPoint {
        val v = when (val p = NumberReader.read(raw)) {
            is ParsedNumber.Ok -> LabValue(p.qualifier, p.value, raw)
            else -> LabValue(null, null, raw)
        }
        return LabPoint(id, name, Analytes.match(name)?.code, date, DatePrecision.DAY, v, unit, specimen, null, "Lab", ref)
    }

    private fun series(name: String, unit: String, values: List<String>, ref: String? = null) =
        SeriesBuilder.build(values.mapIndexed { i, v -> pt("$name$i", name, v, unit, dates.takeLast(values.size)[i], ref) }).single()

    @Test fun readsLabRanges() {
        assertEquals(RefRange(BigDecimal("3.5"), BigDecimal("5.2")), RefRanges.parse("3,5 - 5,2"))
        assertEquals(RefRange(null, BigDecimal("45")), RefRanges.parse("< 45"))
        assertEquals(RefRange(null, BigDecimal("15.0")), RefRanges.parse("=< 15,0"))
        assertEquals(RefRange(BigDecimal("191"), null), RefRanges.parse("> 191"))
        assertEquals(RefRange(BigDecimal("0.56"), BigDecimal("0.98")), RefRanges.parse("18-51 anos: 0,56-0,98"))
        assertEquals(RefRange(BigDecimal("60"), null), RefRanges.parse("< 70 anos : > 60"))
        assertEquals(RefRange(null, BigDecimal("0.50")), RefRanges.parse("Como proteína de estado inflamatório: < 0,50"))
        assertNull(RefRanges.parse("Risco elevado:>160 Risco baixo :<116"))
        assertNull(RefRanges.parse("Risco elevado:>5,0"), "a risk band is not a normal range")
        assertNull(RefRanges.parse("Deficiência : < 20 Insuficiência: 20-30 Suficiência : > 30"))
        assertNull(RefRanges.parse("1,005 - 1,025"), "thousands-or-decimal ambiguity is never guessed")
        assertNull(RefRanges.parse(null))
    }

    @Test fun outOfRangeUsesTheLabsOwnNumberAndQualifier() {
        val s = series("Creatinina", "mg/dL", listOf("1,05", "1,23", "1,26"), "0,60 - 1,20")
        val o = assertNotNull(Insights.outOfRange(s.points.last()))
        assertEquals(Side.HIGH, o.side)
        val crp = series("Proteína C reactiva ultrasensível", "mg/dL", listOf("< 0,06"), "< 0,50")
        assertNull(Insights.outOfRange(crp.points.last()), "<0.06 against <0.50 is inside")
        val low = series("Leucócitos", "x10^9/L", listOf("3,53"), "4,00 - 10,00")
        assertEquals(Side.LOW, Insights.outOfRange(low.points.last())?.side)
        val lt = series("Ferritina", "ng/mL", listOf("< 10"), "20 - 400")
        assertEquals(Side.LOW, Insights.outOfRange(lt.points.last())?.side)
        val unsure = series("Ferritina", "ng/mL", listOf("< 30"), "20 - 400")
        assertNull(Insights.outOfRange(unsure.points.last()), "<30 may be inside 20–400")
    }

    @Test fun consistentChange() {
        val ldl = series("LDL", "mg/dL", listOf("101", "108", "110", "139", "139"))
        val c = assertNotNull(Insights.consistentChange(ldl, null))
        assertEquals(Direction.UP, c.direction); assertEquals(5, c.draws); assertEquals(BigDecimal("38"), c.percent)

        val tsh = series("TSH", "mIU/L", listOf("2.05", "2.01", "1.41", "0.83", "1.03", "0.74"))
        assertEquals(Direction.DOWN, Insights.consistentChange(tsh, null)?.direction, "one small rebound does not hide a steady fall")

        val wbc = series("WBC", "10^9/L", listOf("3.93", "4.61", "4.55", "3.80", "3.53", "3.71"))
        assertNull(Insights.consistentChange(wbc, null), "up and down is not a consistent change")

        val glu = series("Glucose", "mg/dL", listOf("86", "89", "79", "75", "89", "96"))
        assertNull(Insights.consistentChange(glu, null))

        val hcy = series("Homocisteína", "µmol/L", listOf("12,9", "9,5", "8,3"))
        assertEquals(Direction.DOWN, Insights.consistentChange(hcy, null)?.direction)

        val small = series("Sodium", "mmol/L", listOf("139", "141", "143", "144"))
        assertNull(Insights.consistentChange(small, null), "under 15% is not reported")

        val two = series("LDL", "mg/dL", listOf("100", "150"))
        assertNull(Insights.consistentChange(two, null), "two draws are a difference, not a change over time")
    }

    @Test fun nearLimitOnlyWhenMovingTowardIt() {
        val alt = series("ALT", "U/L", listOf("20", "30", "41"), "< 45")
        assertTrue(Insights.consistentChange(alt, RefRanges.parse("< 45"))!!.nearLimit)
        val altLow = series("ALT", "U/L", listOf("11", "17", "23"), "< 45")
        assertFalse(Insights.consistentChange(altLow, RefRanges.parse("< 45"))!!.nearLimit)
    }

    @Test fun spearmanHandlesTies() {
        assertEquals(1.0, Insights.spearman(listOf(1.0, 2.0, 3.0)), 1e-9)
        assertEquals(-1.0, Insights.spearman(listOf(3.0, 2.0, 1.0)), 1e-9)
        assertTrue(Insights.spearman(listOf(101.0, 108.0, 110.0, 139.0, 139.0)) > 0.95)
    }

    @Test fun regimenLinksByName() {
        assertTrue(RegimenLinks.related("B12", "Vitamin B12 (methylcobalamin)"))
        assertTrue(RegimenLinks.related("CREA", "Creatine monohydrate"))
        assertTrue(RegimenLinks.related("VITD25", "Vitamin D3 + K2"))
        assertFalse(RegimenLinks.related("CREA", "Magnesium glycinate"))
        assertFalse(RegimenLinks.related("UNKNOWN", "Creatine"))
    }

    @Test fun reportGroupsAttentionChangesAndRecheck() {
        val pts = mutableListOf<LabPoint>()
        listOf("1,01", "1,04", "1,03", "1,05", "1,23", "1,26").forEachIndexed { i, v -> pts += pt("c$i", "Creatinina", v, "mg/dL", dates[i], "0,60 - 1,20") }
        listOf("101", "108", "110", "139", "139").forEachIndexed { i, v -> pts += pt("l$i", "LDL", v, "mg/dL", dates[i + 1]) }
        listOf("5,4").forEachIndexed { i, v -> pts += pt("a$i", "Lipoproteína (a)", v, "mg/dL", dates[5], "< 30,0") }
        listOf("15", "14").forEachIndexed { i, v -> pts += pt("g$i", "GGT", v, "U/L", dates[i]) }
        pts += pt("u1", "Glucose", "Não detetável", null, dates[5], specimen = "urine")
        val analyses = SeriesBuilder.build(pts).map { SeriesAnalyzer.analyze(it) }
        val r = Insights.build(analyses, listOf(RegimenRef("Creatine", LocalDate.parse("2023-01-01"), null, true)),
            mapOf("CREA" to "5 g creatine daily"), LocalDate.parse("2026-12-16"), reports = 6)

        assertEquals(listOf("CREA"), r.attention.map { it.noteKey })
        assertEquals("5 g creatine daily", r.attention.single().note)
        assertEquals(listOf("Creatine"), r.attention.single().linked.map { it.name })
        assertEquals(listOf("LDL"), r.changes.map { it.noteKey })
        assertEquals("urine", r.markers.first { it.analysis.series.points.first().source.specimen == "urine" }.system)
        assertEquals(RecheckReason.OUT_OF_RANGE, r.recheck.first().reason)
        val due = r.recheck.filter { it.reason == RecheckReason.DUE }
        assertEquals(listOf("GGT"), due.flatMap { it.markers }.map { it.noteKey }, "Lp(a) is once in a lifetime; GGT was followed and is due")
        assertEquals(LocalDate.parse("2017-07-02"), r.firstDate)
    }
}
