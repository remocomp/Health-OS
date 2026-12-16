package os.health.core.importer

import os.health.core.labs.Analyte
import os.health.core.labs.Analytes
import os.health.core.labs.LabValue
import os.health.core.labs.NumberReader
import os.health.core.labs.ParsedNumber
import os.health.core.labs.Qualifier
import java.math.BigDecimal

enum class RowIssue(val en: String, val he: String, val blocking: Boolean = true) {
    VALUE_MISMATCH("The value in the row and the extracted value differ", "הערך בשורה שונה מהערך שחולץ"),
    VALUE_UNREADABLE("The value can't be read with confidence", "לא ניתן לקרוא את הערך בוודאות"),
    QUALIFIER_MISMATCH("The < or > sign differs from the row", "סימן < או > שונה מהשורה"),
    /** Informational: the row keeps its own series and is never converted. */
    UNIT_MISSING("No unit in the report", "אין יחידה בדוח", blocking = false),
    UNIT_UNKNOWN("Unknown unit", "יחידה לא מוכרת"),
    UNIT_NOT_COMPARABLE("Unit can't be converted for this test", "לא ניתן להמיר את היחידה לבדיקה הזו"),
    /** Informational: kept as its own series under the printed name, never merged with others. */
    ANALYTE_UNMAPPED("Test name not in the catalog", "שם הבדיקה לא בקטלוג", blocking = false),
    DATE_MISSING("No collection date", "אין תאריך לקיחה"),
    DATE_APPROXIMATE("Collection date is approximate", "תאריך הלקיחה משוער"),
}

data class ClassifiedRow(
    val source: ImportResult,
    val analyte: Analyte?,
    val value: LabValue?,
    val unit: String?,
    val issues: List<RowIssue>,
) {
    /** Reliable rows can be confirmed in one batch action. Rows with a blocking issue are reviewed beside their source. */
    val reliable get() = issues.none { it.blocking }
}

object RowClassifier {
    fun classify(doc: ImportDocument, row: ImportResult): ClassifiedRow {
        val issues = mutableListOf<RowIssue>()
        if (doc.collectedOn == null) issues += RowIssue.DATE_MISSING
        else if (doc.datePrecision != "day") issues += RowIssue.DATE_APPROXIMATE

        val analyte = Analytes.match(row.rawName)
        if (analyte == null) issues += RowIssue.ANALYTE_UNMAPPED

        val read = NumberReader.read(row.rawValue)
        val stated = row.decimalValue?.let { BigDecimal(it) }
        val statedQ = Qualifier.fromSymbol(row.qualifier)
        val value: LabValue? = when (read) {
            is ParsedNumber.Ok -> {
                if (stated != null && stated.compareTo(read.value) != 0) issues += RowIssue.VALUE_MISMATCH
                if (statedQ != null && statedQ != read.qualifier) issues += RowIssue.QUALIFIER_MISMATCH
                LabValue(read.qualifier, read.value, row.rawValue.trim())
            }
            is ParsedNumber.Qualitative -> {
                if (stated != null) issues += RowIssue.VALUE_MISMATCH
                LabValue(null, null, read.text)
            }
            is ParsedNumber.Ambiguous -> { issues += RowIssue.VALUE_UNREADABLE; null }
        }

        val unit = Analytes.normalizeUnit(row.unit)
        if (value?.number != null) {
            when {
                row.unit.isNullOrBlank() -> issues += RowIssue.UNIT_MISSING
                unit == null && analyte != null -> issues += RowIssue.UNIT_UNKNOWN // only matters where it could be converted
                analyte != null && unit != analyte.canonicalUnit && !analyte.conversions.containsKey(unit) ->
                    issues += RowIssue.UNIT_NOT_COMPARABLE
            }
        }
        return ClassifiedRow(row, analyte, value, unit ?: row.unit?.trim(), issues)
    }
}
