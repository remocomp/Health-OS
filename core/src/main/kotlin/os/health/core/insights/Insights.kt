package os.health.core.insights

import os.health.core.labs.Analytes
import os.health.core.labs.LabSeries
import os.health.core.labs.NumberReader
import os.health.core.labs.ParsedNumber
import os.health.core.labs.Qualifier
import os.health.core.labs.SeriesAnalysis
import os.health.core.labs.SeriesAnalyzer
import os.health.core.labs.SeriesPoint
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.math.abs

/**
 * Descriptive insights over verified lab results. Everything here is arithmetic on the user's own numbers and the
 * range printed by their own lab: no diagnosis, no advice, no population thresholds of our own.
 */

/** A lab's printed reference range, in the unit the lab reported. Either end may be open. */
data class RefRange(val low: BigDecimal?, val high: BigDecimal?) {
    fun text(): String = when {
        low != null && high != null -> "${low.toPlainString()}–${high.toPlainString()}"
        high != null -> "< ${high.toPlainString()}"
        else -> "> ${low!!.toPlainString()}"
    }
}

object RefRanges {
    private val num = """\d+(?:[.,]\d+)?"""
    private val between = Regex("""^($num)\s*[-–—]\s*($num)$""")
    private val below = Regex("""^(?:<|<=|=<|≤)\s*($num)$""")
    private val categoryWords = listOf("risco", "risk", "elevad", "alto", "baixo", "high", "low", "deficien", "insufic", "suficien",
        "negativ", "positiv", "optim", "desejav", "limitrof", "borderline")
    private val above = Regex("""^(?:>|>=|=>|≥)\s*($num)$""")

    /**
     * Reads ranges like "3,5 - 5,2", "< 45", "=< 15,0", "> 191" and one labelled range such as
     * "18-51 anos: 0,56-0,98". Anything with more than one label (risk bands, deficiency bands) is left unread:
     * those are categories, not one normal range.
     */
    fun parse(text: String?): RefRange? {
        if (text.isNullOrBlank()) return null
        var t = text.trim().removePrefix("[").removeSuffix("]").trim()
        val colons = t.count { it == ':' }
        if (colons > 1) return null
        if (colons == 1) {
            // A label that names a risk or a category ("Risco elevado: > 5,0") is not a normal range; an age band is.
            val label = Analytes.normalizeName(t.substringBefore(':'))
            if (categoryWords.any { label.contains(it) }) return null
            t = t.substringAfter(':').trim()
        }
        fun n(s: String) = (NumberReader.read(s) as? ParsedNumber.Ok)?.value
        between.matchEntire(t)?.let { m ->
            val lo = n(m.groupValues[1]); val hi = n(m.groupValues[2])
            return if (lo != null && hi != null && lo < hi) RefRange(lo, hi) else null
        }
        below.matchEntire(t)?.let { m -> return n(m.groupValues[1])?.let { RefRange(null, it) } }
        above.matchEntire(t)?.let { m -> return n(m.groupValues[1])?.let { RefRange(it, null) } }
        return null
    }
}

enum class Side { HIGH, LOW }
enum class Direction { UP, DOWN }

data class OutOfRange(val side: Side, val point: SeriesPoint, val range: RefRange)

/** Values that moved the same way across at least three draws, by at least [Insights.MIN_CHANGE_PERCENT]. */
data class ConsistentChange(
    val direction: Direction,
    val draws: Int,
    val first: SeriesPoint,
    val last: SeriesPoint,
    val percent: BigDecimal,
    /** The latest value sits in the last 15% of the lab's range, on the side it is moving toward. */
    val nearLimit: Boolean,
)

data class RegimenRef(val name: String, val start: LocalDate?, val stop: LocalDate?, val active: Boolean)

data class MarkerInsight(
    val analysis: SeriesAnalysis,
    val noteKey: String,
    val system: String,
    val range: RefRange?,
    val outOfRange: OutOfRange?,
    val change: ConsistentChange?,
    val note: String?,
    val linked: List<RegimenRef>,
) {
    val latest: SeriesPoint get() = analysis.series.points.last()
    val needsAttention: Boolean get() = outOfRange != null || change?.nearLimit == true
}

enum class RecheckReason { OUT_OF_RANGE, CHANGING, DUE }

data class RecheckItem(val reason: RecheckReason, val system: String, val markers: List<MarkerInsight>, val lastDate: LocalDate?)

data class SystemSummary(val system: String, val markers: List<MarkerInsight>) {
    val outOfRange get() = markers.count { it.outOfRange != null }
    val changing get() = markers.count { it.change != null }
    val lastDate get() = markers.mapNotNull { it.latest.source.drawDate }.maxOrNull()
}

data class InsightReport(
    val markers: List<MarkerInsight>,
    val attention: List<MarkerInsight>,
    val changes: List<MarkerInsight>,
    val systems: List<SystemSummary>,
    val recheck: List<RecheckItem>,
    val reports: Int,
    val firstDate: LocalDate?,
    val lastDate: LocalDate?,
) {
    fun byKey(seriesKey: String) = markers.firstOrNull { it.analysis.series.key == seriesKey }
}

object Insights {
    const val MIN_CHANGE_PERCENT = 15
    const val WINDOW = 6
    const val MIN_RANK_CORRELATION = 0.8
    const val RECHECK_MONTHS = 12L

    /** Markers that are fixed for life or answered once: never listed as due again. */
    val ONCE = setOf("LPA", "TTG_IGA", "RF", "C3", "C4")

    /**
     * Small counts and percentages of the white cell differential and platelet indices swing a lot between tests.
     * They are still flagged when outside the lab's range, but not reported as changes or as near a limit.
     */
    val NOISY = setOf("NEUT_PCT", "LYM_PCT", "MONO_PCT", "EOS_PCT", "BASO_PCT", "EOS_ABS", "BASO_ABS", "MONO_ABS",
        "MPV", "PDW", "PCT_PLT", "RDW")

    val SYSTEM_ORDER = listOf("lipids", "kidney", "liver", "metabolic", "inflammation", "blood count", "thyroid", "hormones",
        "vitamins", "iron", "electrolytes", "proteins", "coagulation", "muscle", "immunology", "urine", "other")

    fun noteKey(series: LabSeries) = series.analyte?.code ?: series.key

    fun outOfRange(point: SeriesPoint): OutOfRange? {
        val range = RefRanges.parse(point.source.referenceText) ?: return null
        val v = point.source.value
        val n = v.number ?: return null
        return when (v.qualifier ?: Qualifier.EQ) {
            Qualifier.EQ -> when {
                range.high != null && n > range.high -> OutOfRange(Side.HIGH, point, range)
                range.low != null && n < range.low -> OutOfRange(Side.LOW, point, range)
                else -> null
            }
            // "<1" is below a low limit only when 1 itself is at or under it; otherwise it may be anywhere below 1.
            Qualifier.LT, Qualifier.LE -> if (range.low != null && n <= range.low) OutOfRange(Side.LOW, point, range) else null
            Qualifier.GT, Qualifier.GE -> if (range.high != null && n >= range.high) OutOfRange(Side.HIGH, point, range) else null
        }
    }

    fun consistentChange(series: LabSeries, range: RefRange?): ConsistentChange? {
        val pts = SeriesAnalyzer.comparable(series).takeLast(WINDOW)
        if (pts.size < 3) return null
        val vals = pts.map { it.displayValue!!.toDouble() }
        val first = vals.first(); val last = vals.last()
        if (first == 0.0) return null
        val pct = (last - first) / abs(first) * 100
        if (abs(pct) < MIN_CHANGE_PERCENT) return null
        val consistent = if (pts.size == 3) {
            (vals[1] - vals[0]) * (vals[2] - vals[1]) > 0 && (vals[1] - vals[0]) * pct > 0
        } else {
            val rho = spearman(vals)
            abs(rho) >= MIN_RANK_CORRELATION && rho * pct > 0
        }
        if (!consistent) return null
        val dir = if (pct > 0) Direction.UP else Direction.DOWN
        val latest = pts.last()
        return ConsistentChange(dir, pts.size, pts.first(), latest,
            BigDecimal(pct).setScale(0, RoundingMode.HALF_UP), nearLimit(latest, range, dir))
    }

    private fun nearLimit(p: SeriesPoint, range: RefRange?, dir: Direction): Boolean {
        // The range is in the lab's own unit, so compare the lab's own number, not a converted one.
        val n = p.source.value.number?.toDouble() ?: return false
        if (range == null) return false
        val lo = range.low?.toDouble(); val hi = range.high?.toDouble()
        return when (dir) {
            Direction.UP -> hi != null && n <= hi && (if (lo != null) (n - lo) / (hi - lo) >= 0.85 else n >= hi * 0.85)
            Direction.DOWN -> lo != null && n >= lo && (if (hi != null) (n - lo) / (hi - lo) <= 0.15 else n <= lo * 1.15)
        }
    }

    /** Spearman rank correlation of values against their order in time, with average ranks for ties. */
    fun spearman(values: List<Double>): Double {
        val n = values.size
        if (n < 2) return 0.0
        val order = values.indices.sortedBy { values[it] }
        val ranks = DoubleArray(n)
        var i = 0
        while (i < n) {
            var j = i
            while (j + 1 < n && values[order[j + 1]] == values[order[i]]) j++
            val avg = (i + j) / 2.0 + 1
            for (k in i..j) ranks[order[k]] = avg
            i = j + 1
        }
        val t = DoubleArray(n) { it + 1.0 }
        val mr = ranks.average(); val mt = t.average()
        var num = 0.0; var dr = 0.0; var dt = 0.0
        for (k in 0 until n) { num += (ranks[k] - mr) * (t[k] - mt); dr += (ranks[k] - mr) * (ranks[k] - mr); dt += (t[k] - mt) * (t[k] - mt) }
        return if (dr == 0.0 || dt == 0.0) 0.0 else num / Math.sqrt(dr * dt)
    }

    fun build(
        analyses: List<SeriesAnalysis>,
        regimens: List<RegimenRef>,
        notes: Map<String, String>,
        today: LocalDate,
        reports: Int = 0,
    ): InsightReport {
        val markers = analyses.map { a ->
            val s = a.series
            val latest = s.points.last()
            val range = RefRanges.parse(latest.source.referenceText)
            val system = when {
                s.points.any { it.source.specimen?.let(Analytes::normalizeName)?.let { sp -> sp.startsWith("urin") || sp == "urine" } == true } -> "urine"
                else -> s.analyte?.system ?: "other"
            }
            val key = noteKey(s)
            // Changes are described only for catalogued markers outside the noisy set and outside urine strips.
            val change = if (s.analyte != null && s.analyte.code !in NOISY && system != "urine") consistentChange(s, range) else null
            MarkerInsight(a, key, system, range, outOfRange(latest), change, notes[key]?.takeIf { it.isNotBlank() },
                s.analyte?.let { an -> regimens.filter { RegimenLinks.related(an.code, it.name) } } ?: emptyList())
        }
        val byDateDesc = compareByDescending<MarkerInsight> { it.latest.source.drawDate }
        val attention = markers.filter { it.needsAttention }
            .sortedWith(compareBy<MarkerInsight> { if (it.outOfRange != null) 0 else 1 }.then(byDateDesc))
        val changes = markers.filter { it.change != null && !it.needsAttention }
            .sortedWith(compareByDescending<MarkerInsight> { it.change!!.percent.abs() })
        val systems = markers.groupBy { it.system }.map { (k, v) -> SystemSummary(k, v.sortedBy { it.analysis.series.displayName }) }
            .sortedBy { SYSTEM_ORDER.indexOf(it.system).let { i -> if (i < 0) 99 else i } }

        val recheck = mutableListOf<RecheckItem>()
        attention.filter { it.outOfRange != null }.forEach { recheck += RecheckItem(RecheckReason.OUT_OF_RANGE, it.system, listOf(it), it.latest.source.drawDate) }
        (attention.filter { it.outOfRange == null } + changes).forEach { recheck += RecheckItem(RecheckReason.CHANGING, it.system, listOf(it), it.latest.source.drawDate) }
        val listed = recheck.flatMap { it.markers }.map { it.noteKey }.toSet()
        // Due again: markers the user has followed (measured on two or more days), last measured a year ago or more.
        // One series per analyte: the most recent one.
        val followed = markers.filter { m ->
            m.analysis.series.analyte != null && m.system != "urine" && m.noteKey !in ONCE && m.noteKey !in listed &&
                SeriesAnalyzer.comparable(m.analysis.series).size >= 2
        }.groupBy { it.noteKey }.values.map { g -> g.maxBy { it.latest.source.drawDate ?: LocalDate.MIN } }
        followed.filter { m -> m.latest.source.drawDate?.let { ChronoUnit.MONTHS.between(it, today) >= RECHECK_MONTHS } == true }
            .groupBy { it.system }
            .toSortedMap(compareBy { SYSTEM_ORDER.indexOf(it).let { i -> if (i < 0) 99 else i } })
            .forEach { (sys, list) -> recheck += RecheckItem(RecheckReason.DUE, sys, list, list.mapNotNull { it.latest.source.drawDate }.maxOrNull()) }

        val dates = markers.mapNotNull { it.latest.source.drawDate } + markers.flatMap { m -> m.analysis.series.points.mapNotNull { it.source.drawDate } }
        return InsightReport(markers, attention, changes, systems, recheck, reports, dates.minOrNull(), dates.maxOrNull())
    }
}

/**
 * Which recorded supplements or medications plainly concern a marker, by name. Used only to show when something was
 * started next to that marker's results; it never says that one caused the other.
 */
object RegimenLinks {
    private val links: Map<String, List<String>> = mapOf(
        "B12" to listOf("b12", "cobalamin", "b complex", "b-complex"),
        "FOLATE" to listOf("folate", "folic", "folinic", "methylfolate", "b complex", "b-complex"),
        "HCY" to listOf("b12", "cobalamin", "folate", "folic", "methylfolate", "b6", "pyridox", "tmg", "betaine", "b complex", "b-complex"),
        "VITD25" to listOf("vitamin d", "vit d", "d3", "cholecalciferol"),
        "FERRITIN" to listOf("iron", "ferrous", "bisglycinate iron"),
        "IRON" to listOf("iron", "ferrous"),
        "TSAT" to listOf("iron", "ferrous"),
        "MG" to listOf("magnesium"),
        "CREA" to listOf("creatine"),
        "EGFR" to listOf("creatine"),
        "CYSC" to listOf("creatine"),
        "LDL" to listOf("statin", "ezetimibe", "omega", "fish oil", "psyllium", "berberine", "red yeast", "niacin"),
        "CHOL" to listOf("statin", "ezetimibe", "omega", "fish oil", "psyllium", "berberine", "red yeast", "niacin"),
        "APOB" to listOf("statin", "ezetimibe", "omega", "fish oil", "psyllium", "berberine", "red yeast", "niacin"),
        "NONHDL" to listOf("statin", "ezetimibe", "omega", "fish oil", "psyllium", "berberine", "red yeast", "niacin"),
        "TG" to listOf("omega", "fish oil", "epa", "niacin"),
        "HSCRP" to listOf("omega", "fish oil"),
        "GLU" to listOf("metformin", "berberine", "inositol"),
        "HBA1C" to listOf("metformin", "berberine", "inositol"),
        "INSULIN" to listOf("metformin", "berberine", "inositol"),
        "TSH" to listOf("levothyroxine", "thyroxine", "iodine", "kelp", "selenium", "biotin"),
        "FT4" to listOf("levothyroxine", "thyroxine", "iodine", "kelp", "biotin"),
        "TESTO" to listOf("testosterone", "tongkat", "ashwagandha", "zinc", "boron", "biotin"),
        "TESTO_FREE" to listOf("testosterone", "tongkat", "ashwagandha", "boron"),
        "SHBG" to listOf("boron", "testosterone"),
    )

    fun related(analyteCode: String, regimenName: String): Boolean {
        val n = " " + Analytes.normalizeName(regimenName) + " "
        return links[analyteCode]?.any { w -> n.contains(Analytes.normalizeName(w)) } == true
    }
}
