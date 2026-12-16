package os.health.core.importer

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class RowClassifierTest {
    private val doc = ImportDocument("d1", collectedOn = "2024-06-15", datePrecision = "day")
    private fun row(name: String, value: String, unit: String?, dec: String? = null, q: String? = null) =
        ImportResult(1, "$name $value ${unit ?: ""}", name, value, q, dec, unit)

    @Test fun reliableRow() {
        val c = RowClassifier.classify(doc, row("Glicose", "91", "mg/dL", "91", "="))
        assertTrue(c.reliable); assertEquals("GLU", c.analyte!!.code)
    }

    @Test fun decimalCommaMatchesDotDecimal() {
        assertTrue(RowClassifier.classify(doc, row("Creatinina", "0,92", "mg/dl", "0.92")).reliable)
    }

    @Test fun mismatchGoesToReview() {
        assertEquals(listOf(RowIssue.VALUE_MISMATCH), RowClassifier.classify(doc, row("Glicose", "91", "mg/dL", "9.1")).issues)
    }

    @Test fun lessThanKeepsQualifier() {
        val c = RowClassifier.classify(doc, row("Ferritina", "<5", "ng/mL", "5", "<"))
        assertTrue(c.reliable); assertEquals("<", c.value!!.qualifier!!.symbol)
    }

    @Test fun qualifierDisagreementIsFlagged() {
        assertTrue(RowIssue.QUALIFIER_MISMATCH in RowClassifier.classify(doc, row("Ferritina", "<5", "ng/mL", "5", "=")).issues)
    }

    @Test fun unknownNameAndUnitAndMonthDate() {
        val c = RowClassifier.classify(doc.copy(collectedOn = "2024-06", datePrecision = "month"), row("Xyzzy", "3", "furlongs"))
        assertEquals(setOf(RowIssue.ANALYTE_UNMAPPED, RowIssue.DATE_APPROXIMATE), c.issues.toSet()); assertTrue(!c.reliable)
    }

    @Test fun qualitativeResultKeepsText() {
        val c = RowClassifier.classify(doc, row("HbA1c", "Negativo", null))
        assertEquals("Negativo", c.value!!.text); assertEquals(null, c.value!!.number); assertTrue(c.reliable)
    }

    @Test fun thousandsAmbiguityIsNotGuessed() {
        assertTrue(RowIssue.VALUE_UNREADABLE in RowClassifier.classify(doc, row("Ferritina", "1.234", "ng/mL")).issues)
    }

    @Test fun missingDateVisible() {
        assertTrue(RowIssue.DATE_MISSING in RowClassifier.classify(doc.copy(collectedOn = null, datePrecision = null), row("Glicose", "91", "mg/dL")).issues)
    }
}

class RealReportSpellingsTest {
    private fun code(n: String) = os.health.core.labs.Analytes.match(n)?.code
    @Test fun clalitAndPortugueseNames() {
        assertEquals("ALT", code("GPT (ALT)")); assertEquals("ALT", code("ALT(GPT)-ALANINA AMINOTRANSFERASE"))
        assertEquals("HDL", code("CHOLESTEROL- HDL")); assertEquals("LDL", code("CHOLESTEROL-LDL calc"))
        assertEquals("VITD25", code("VITAMIN D (25-OH)")); assertEquals("VITD25", code("VITAMINA D3 (25-OH)"))
        assertEquals("FT4", code("T4- FREE")); assertEquals("FT4", code("F T4 - TIROXINA LIVRE")); assertEquals("FT4", code("Tiroxina livre (FT4)"))
        assertEquals("TSH", code("TSH - TIREOESTIMULINA")); assertEquals("WBC", code("Leucócitos")); assertEquals("NEUT_PCT", code("NEUT%"))
        assertEquals("LPA", code("LIPOPROTEINA (a) - Lp(a)")); assertEquals("CHOL_HDL_RATIO", code("RAZÃO COL.TOTAL/COL.HDL"))
        assertEquals("SHBG", code("SHBG-GLOBULINA LIGADA ÀS HORMONAS SEXUAIS")); assertEquals("CK", code("CK-CREAT.KINASE(CPK)"))
    }
    @Test fun unitSpellingsMeanTheSameQuantity() {
        val u = os.health.core.labs.Analytes::normalizeUnit
        assertEquals(u("K/ul"), u("x10^9/L")); assertEquals(u("M/ul"), u("x10^6/µL")); assertEquals("mIU/L", u("µUI/mL"))
        // Free T4: 16.36 pmol/L is 1.27 ng/dL (factor 12.87)
        val ft4 = os.health.core.labs.Analytes.byCode("FT4")!!
        assertEquals(java.math.BigDecimal("1.27"), os.health.core.labs.Analytes.toCanonical(ft4, java.math.BigDecimal("16.36"), "pmol/L")!!.setScale(2, java.math.RoundingMode.HALF_UP))
    }
    @Test fun unitlessIndexIsReliableAndUnmappedNameIsKept() {
        val doc = ImportDocument("d", collectedOn = "2019-01-06", datePrecision = "day")
        assertTrue(RowClassifier.classify(doc, ImportResult(1, "34.2 FREE ANDROGEN INDEX", "FREE ANDROGEN INDEX", "34.2", null, "34.2", null)).reliable)
        assertTrue(RowClassifier.classify(doc, ImportResult(1, "3.1 MPXI", "MPXI", "3.1", null, "3.1", null)).reliable)
        assertTrue(!RowClassifier.classify(doc, ImportResult(1, "10> RHEUMATOID FACTOR", "RHEUMATOID FACTOR", "10>", null, null, null)).reliable)
    }
}
