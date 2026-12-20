package os.health.core.labs

import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate

enum class DatePrecision { DAY, MONTH, YEAR, UNKNOWN }

/** One stored result, as the analysis layer sees it. Only verified rows ever get here. */
data class LabPoint(
    val id: String,
    val rawName: String,
    val analyteCode: String?,
    val drawDate: LocalDate?,
    val datePrecision: DatePrecision,
    val value: LabValue,
    val unit: String?,
    val specimen: String?,
    val method: String?,
    val labName: String?,
    val referenceText: String?,
)

data class SeriesPoint(
    val source: LabPoint,
    /** Value in the series display unit. Null for qualitative or censored results. */
    val displayValue: BigDecimal?,
    val converted: Boolean,
)

data class LabSeries(
    val key: String,
    val analyte: Analyte?,
    val displayName: String,
    val displayUnit: String?,
    val points: List<SeriesPoint>,
)

/**
 * Groups verified results into series of points that may honestly be compared.
 * Different specimens, unknown units or units without a tested conversion never share a series.
 */
object SeriesBuilder {
    fun build(points: List<LabPoint>): List<LabSeries> {
        val groups = linkedMapOf<String, MutableList<SeriesPoint>>()
        val meta = mutableMapOf<String, Triple<Analyte?, String, String?>>()
        for (p in points) {
            val analyte = p.analyteCode?.let { Analytes.byCode(it) }
            val specimen = p.specimen?.let { Analytes.normalizeName(it) }.orEmpty()
            val unit = Analytes.normalizeUnit(p.unit)
            val (unitKey, displayUnit, value, converted) = when {
                analyte != null && p.value.number != null && Analytes.toCanonical(analyte, p.value.number, p.unit) != null ->
                    Quad(analyte.canonicalUnit, analyte.canonicalUnit,
                        Analytes.toCanonical(analyte, p.value.number, p.unit), unit != analyte.canonicalUnit)
                analyte != null && p.value.number == null && (unit == null || unit == analyte.canonicalUnit || analyte.conversions.containsKey(unit)) ->
                    Quad(analyte.canonicalUnit, analyte.canonicalUnit, null, false)
                else -> Quad("u:" + (unit ?: p.unit?.trim().orEmpty()), unit ?: p.unit, p.value.number, false)
            }
            val nameKey = analyte?.code ?: ("raw:" + Analytes.normalizeName(p.rawName))
            val key = "$nameKey|$specimen|$unitKey"
            val shown = if (p.value.isExactNumber) value else null
            groups.getOrPut(key) { mutableListOf() } += SeriesPoint(p, shown, converted)
            val label = (analyte?.nameEn ?: p.rawName.trim()) + if (specimen.isNotEmpty()) " ($specimen)" else ""
            meta.putIfAbsent(key, Triple(analyte, label, if (p.value.number == null && analyte != null && unit == null) null else displayUnit))
        }
        return groups.map { (k, pts) ->
            val (a, name, unit) = meta.getValue(k)
            LabSeries(k, a, name, unit, pts.sortedWith(compareBy<SeriesPoint> { it.source.drawDate }.thenBy { it.source.id }))
        }
    }
}

private data class Quad(val a: String, val b: String?, val c: BigDecimal?, val d: Boolean)

data class Difference(
    val previous: SeriesPoint,
    val latest: SeriesPoint,
    val absolute: BigDecimal,
    /** Null when the previous value is zero or a percentage would mislead. */
    val percent: BigDecimal?,
    val labChanged: Boolean,
    val methodChanged: Boolean,
    val unitConverted: Boolean,
)

data class TrendCandidate(val ruleId: String, val ruleVersion: String, val description: String)

/** A validated, versioned, marker specific rule. None ship until clinically reviewed. */
interface TrendRule {
    val id: String
    val version: String
    val analyteCode: String
    fun evaluate(points: List<SeriesPoint>): TrendCandidate?
}

data class SeriesAnalysis(
    val series: LabSeries,
    val comparableDraws: Int,
    val difference: Difference?,
    val trend: TrendCandidate?,
    val notes: List<String>,
)

object SeriesAnalyzer {
    const val MIN_DRAWS_FOR_TREND = 3

    fun analyze(series: LabSeries, rules: List<TrendRule> = emptyList()): SeriesAnalysis {
        val notes = mutableListOf<String>()
        // Only exact numbers with a real day can be compared; one value per day (latest id wins is
        // not acceptable, so duplicates on the same day are reported instead of picked).
        val sameDay = series.points.filter {
            it.displayValue != null && it.source.drawDate != null && it.source.datePrecision == DatePrecision.DAY
        }.groupBy { it.source.drawDate!! }.filterValues { g -> g.size > 1 && g.map { it.displayValue!!.stripTrailingZeros() }.distinct().size > 1 }.keys
        if (sameDay.isNotEmpty()) notes += "More than one value on ${sameDay.sorted().joinToString()}; those days are left out of comparisons"
        val usable = comparable(series)

        val censored = series.points.count { it.source.value.isNumeric && !it.source.value.isExactNumber }
        if (censored > 0) notes += "$censored result(s) reported as a limit (e.g. <5) are shown but not used in calculations"
        val approx = series.points.count { it.source.datePrecision != DatePrecision.DAY }
        if (approx > 0) notes += "$approx result(s) have an approximate date and are not used in calculations"

        val diff = if (usable.size >= 2) {
            val prev = usable[usable.size - 2]; val last = usable.last()
            val a = last.displayValue!!.subtract(prev.displayValue!!)
            val pct = if (prev.displayValue.signum() == 0) null
                else a.multiply(BigDecimal(100)).divide(prev.displayValue.abs(), 1, RoundingMode.HALF_UP)
            Difference(prev, last, a, pct,
                labChanged = !same(prev.source.labName, last.source.labName),
                methodChanged = !same(prev.source.method, last.source.method),
                unitConverted = prev.converted || last.converted)
        } else null

        val trend = if (usable.size >= MIN_DRAWS_FOR_TREND && series.analyte != null) {
            rules.filter { it.analyteCode == series.analyte.code }.firstNotNullOfOrNull { it.evaluate(usable) }
        } else null
        if (usable.size < MIN_DRAWS_FOR_TREND) notes += "Fewer than $MIN_DRAWS_FOR_TREND comparable draws: history only, no trend"
        else if (trend == null) notes += "No validated trend rule for this marker: history only"

        return SeriesAnalysis(series, usable.size, diff, trend, notes)
    }

    /**
     * Points that may be compared over time: exact numbers with a real day, one per day. Two equal values on the same
     * day (a duplicated report) count once; two different values on the same day are left out.
     */
    fun comparable(series: LabSeries): List<SeriesPoint> {
        val exact = series.points.filter {
            it.displayValue != null && it.source.drawDate != null && it.source.datePrecision == DatePrecision.DAY
        }
        return exact.groupBy { it.source.drawDate!! }.values.mapNotNull { g ->
            if (g.map { it.displayValue!!.stripTrailingZeros() }.distinct().size == 1) g.maxBy { it.source.id } else null
        }.sortedBy { it.source.drawDate }
    }

    private fun same(a: String?, b: String?) =
        (a?.let { Analytes.normalizeName(it) } ?: "") == (b?.let { Analytes.normalizeName(it) } ?: "")
}

/** Decimal places worth showing for a series: those of its original, unconverted values (max 2). */
fun displayScale(points: List<SeriesPoint>): Int =
    points.filter { !it.converted && it.source.value.number != null }.maxOfOrNull { maxOf(0, it.source.value.number!!.stripTrailingZeros().scale()) }
        ?.coerceAtMost(2) ?: 1
