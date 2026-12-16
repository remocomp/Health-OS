package os.health.core.labs

import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LabsTest {
    private fun r(v: BigDecimal?, s: Int) = v!!.setScale(s, RoundingMode.HALF_UP)
    private fun canon(code: String, v: String, unit: String) = Analytes.toCanonical(Analytes.byCode(code)!!, BigDecimal(v), unit)

    @Test fun numberReader() {
        assertEquals(BigDecimal("5.2"), (NumberReader.read("5,2") as ParsedNumber.Ok).value)
        assertEquals(Qualifier.LT, (NumberReader.read("< 5") as ParsedNumber.Ok).qualifier)
        assertEquals(Qualifier.GE, (NumberReader.read("≥90") as ParsedNumber.Ok).qualifier)
        assertEquals(0, BigDecimal("1200").compareTo((NumberReader.read("1,2x10^3") as ParsedNumber.Ok).value))
        assertEquals(0, BigDecimal("4500").compareTo((NumberReader.read("4.5E3") as ParsedNumber.Ok).value))
        assertEquals(BigDecimal("0.123"), (NumberReader.read("0.123") as ParsedNumber.Ok).value)
        assertEquals(BigDecimal("1234.5"), (NumberReader.read("1.234,5") as ParsedNumber.Ok).value)
        assertIs<ParsedNumber.Ambiguous>(NumberReader.read("1,234"))
        assertIs<ParsedNumber.Qualitative>(NumberReader.read("Positivo"))
    }

    // One test per conversion factor (spec §04.4).
    @Test fun glucose() { assertEquals(BigDecimal("90.08"), r(canon("GLU", "5", "mmol/L"), 2)) }
    @Test fun cholesterol() { assertEquals(BigDecimal("193.35"), r(canon("CHOL", "5", "mmol/l"), 2)) }
    @Test fun ldl() { assertEquals(BigDecimal("116.01"), r(canon("LDL", "3", "mmol/L"), 2)) }
    @Test fun hdl() { assertEquals(BigDecimal("58.01"), r(canon("HDL", "1.5", "mmol/L"), 2)) }
    @Test fun triglycerides() { assertEquals(BigDecimal("132.86"), r(canon("TG", "1.5", "mmol/L"), 2)) }
    @Test fun creatinine() { assertEquals(BigDecimal("1.00"), r(canon("CREA", "88.42", "umol/L"), 2)) }
    @Test fun vitaminD() { assertEquals(BigDecimal("30.0"), r(canon("VITD25", "74.88", "nmol/L"), 1)) }
    @Test fun hba1c() { assertEquals(BigDecimal("5.81"), r(canon("HBA1C", "40", "mmol/mol"), 2)) }
    @Test fun b12() { assertEquals(BigDecimal("406.5"), r(canon("B12", "300", "pmol/L"), 1)) }
    @Test fun ferritin() { assertEquals(BigDecimal("50"), canon("FERRITIN", "50", "ug/L")) }
    @Test fun hemoglobin() { assertEquals(BigDecimal("14.2"), r(canon("HB", "142", "g/L"), 1)) }
    @Test fun noUntestedConversion() { assertNull(canon("TSH", "2", "pmol/L")); assertNull(canon("GLU", "5", "furlongs")) }

    @Test fun matchesAcrossLanguages() {
        assertEquals("LDL", Analytes.match("Colesterol LDL")?.code)
        assertEquals("GLU", Analytes.match("  GLICOSE ")?.code)
        assertEquals("VITD25", Analytes.match("25-Hidroxivitamina D")?.code)
        assertEquals("HBA1C", Analytes.match("המוגלובין מסוכרר")?.code)
        assertEquals("CHOL", Analytes.match("Colesterol Total")?.code)
        assertNull(Analytes.match("Colesterol não-HDL"))
    }

    private fun pt(id: String, date: String?, v: String, unit: String = "mg/dL", code: String? = "LDL", q: Qualifier = Qualifier.EQ,
                   lab: String? = "Lab A", method: String? = null, prec: DatePrecision = DatePrecision.DAY, specimen: String? = null) =
        LabPoint(id, "LDL", code, date?.let(LocalDate::parse), prec, LabValue(q, BigDecimal(v), v), unit, specimen, method, lab, null)

    @Test fun twoPointsAreOnlyADifference() {
        val s = SeriesBuilder.build(listOf(pt("a", "2024-01-10", "120"), pt("b", "2024-07-10", "3", unit = "mmol/L")))
        assertEquals(1, s.size)
        val a = SeriesAnalyzer.analyze(s.single())
        val d = assertNotNull(a.difference)
        assertEquals(BigDecimal("-3.99"), d.absolute.setScale(2, RoundingMode.HALF_UP))
        assertTrue(d.unitConverted); assertNull(a.trend)
        assertTrue(a.notes.any { it.startsWith("Fewer than 3") })
    }

    @Test fun lessThanIsNotPlottedAsTheNumber() {
        val s = SeriesBuilder.build(listOf(pt("a", "2024-01-10", "5", q = Qualifier.LT), pt("b", "2024-03-10", "7")))
        assertNull(s.single().points.first().displayValue)
        assertNull(SeriesAnalyzer.analyze(s.single()).difference)
    }

    @Test fun incompatibleUnitsAndSpecimensStaySeparate() {
        val s = SeriesBuilder.build(listOf(pt("a", "2024-01-10", "120"), pt("b", "2024-02-10", "3", unit = "mg/L"),
            pt("c", "2024-03-10", "100", specimen = "urine")))
        assertEquals(3, s.size)
    }

    @Test fun approximateDatesAndLabChangesAnnotated() {
        val s = SeriesBuilder.build(listOf(pt("a", "2024-01-01", "120", prec = DatePrecision.MONTH),
            pt("b", "2024-02-10", "110"), pt("c", "2024-03-10", "100", lab = "Lab B", method = "direct")))
        val a = SeriesAnalyzer.analyze(s.single())
        assertEquals(2, a.comparableDraws)
        assertTrue(a.difference!!.labChanged); assertTrue(a.difference!!.methodChanged)
        assertEquals(BigDecimal("-9.1"), a.difference!!.percent)
        assertTrue(a.notes.any { it.contains("approximate date") })
    }

    @Test fun trendNeedsThreeDrawsAndARule() {
        val pts = listOf(pt("a", "2024-01-10", "130"), pt("b", "2024-02-10", "120"), pt("c", "2024-03-10", "110"))
        val s = SeriesBuilder.build(pts).single()
        assertNull(SeriesAnalyzer.analyze(s).trend)
        val rule = object : TrendRule {
            override val id = "test"; override val version = "1"; override val analyteCode = "LDL"
            override fun evaluate(points: List<SeriesPoint>) = TrendCandidate(id, version, "falling")
        }
        assertEquals("falling", SeriesAnalyzer.analyze(s, listOf(rule)).trend?.description)
        val two = SeriesBuilder.build(pts.take(2)).single()
        assertNull(SeriesAnalyzer.analyze(two, listOf(rule)).trend)
    }

    @Test fun zeroDenominatorHasNoPercent() {
        val s = SeriesBuilder.build(listOf(pt("a", "2024-01-10", "0"), pt("b", "2024-02-10", "3")))
        assertNull(SeriesAnalyzer.analyze(s.single()).difference!!.percent)
    }
}

class TextResultsTest {
    @org.junit.jupiter.api.Test fun wordsWithDigitsAreText() {
        kotlin.test.assertIs<ParsedNumber.Qualitative>(NumberReader.read("É PORTADOR DA MUTAÇÃO A1298C DO GENE MTHFR"))
        kotlin.test.assertIs<ParsedNumber.Qualitative>(NumberReader.read("Não revelou (< 0,1 g/L)"))
        kotlin.test.assertIs<ParsedNumber.Ok>(NumberReader.read("< 0,06"))
        kotlin.test.assertEquals("CL", Analytes.match("CLORETOS (Cl-)")?.code)
    }
}
