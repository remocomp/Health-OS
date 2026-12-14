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
        assertEquals(setOf(RowIssue.ANALYTE_UNMAPPED, RowIssue.UNIT_UNKNOWN, RowIssue.DATE_APPROXIMATE), c.issues.toSet())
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
