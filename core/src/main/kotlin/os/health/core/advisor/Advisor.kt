package os.health.core.advisor

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import os.health.core.insights.InsightReport
import os.health.core.insights.MarkerInsight
import os.health.core.labs.displayScale
import java.math.RoundingMode
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.math.roundToInt

/**
 * The AI advisor's plumbing that needs no Android: what goes into a request, how the request is worded, and how a
 * reply is read back. The context carries numbers and dates only: no name, no identity numbers, no file contents.
 */

@Serializable
data class AdvisorProfile(
    val birthYear: Int? = null,
    val sex: String? = null,
    val heightCm: Int? = null,
    val weightKg: Double? = null,
    val training: String? = null,
    val diet: String? = null,
    val goals: String? = null,
    val other: String? = null,
)

data class AdvisorRegimen(
    val name: String, val kind: String, val amount: String?, val unit: String?, val schedule: String?,
    val start: String?, val stop: String?, val purpose: String?, val active: Boolean,
)

data class WearableDay(
    val date: LocalDate, val sleepMin: Int?, val restingHr: Int?, val hrvMs: Int?, val steps: Int?, val workoutsMin: Int?,
    val spo2: Double?, val respRate: Double?,
)

data class UserReport(val date: LocalDate?, val kind: String, val detail: String)

data class AdvisorExperiment(
    val title: String, val change: String, val marker: String?, val start: LocalDate, val retest: LocalDate?,
    val baseline: String?, val latest: String?, val status: String,
)

data class AdvisorInput(
    val profile: AdvisorProfile,
    val insights: InsightReport,
    val regimens: List<AdvisorRegimen>,
    val wearable: List<WearableDay>,
    val reports: List<UserReport>,
    val experiments: List<AdvisorExperiment>,
    val previousSummary: String?,
    val previousDate: LocalDate?,
    val today: LocalDate,
)

object AdvisorContext {
    fun build(i: AdvisorInput): String {
        val sb = StringBuilder()
        sb.appendLine("TODAY: ${i.today}")
        sb.appendLine().appendLine("# PERSON")
        val p = i.profile
        val age = p.birthYear?.let { i.today.year - it }
        sb.appendLine(listOfNotNull(age?.let { "age about $it" }, p.sex?.let { "sex $it" }, p.heightCm?.let { "height $it cm" },
            p.weightKg?.let { "weight ${trim(it)} kg" }).joinToString(", ").ifBlank { "not given" })
        p.training?.takeIf { it.isNotBlank() }?.let { sb.appendLine("Training: $it") }
        p.diet?.takeIf { it.isNotBlank() }?.let { sb.appendLine("Diet: $it") }
        p.goals?.takeIf { it.isNotBlank() }?.let { sb.appendLine("Goals: $it") }
        p.other?.takeIf { it.isNotBlank() }?.let { sb.appendLine("Other: $it") }

        sb.appendLine().appendLine("# SUPPLEMENTS AND MEDICATIONS")
        val active = i.regimens.filter { it.active }; val stopped = i.regimens.filter { !it.active }
        if (active.isEmpty()) sb.appendLine("Active: none recorded")
        active.forEach { sb.appendLine("- ACTIVE ${regimen(it)}") }
        stopped.take(20).forEach { sb.appendLine("- STOPPED ${regimen(it)}") }

        sb.appendLine().appendLine("# BLOOD AND URINE TESTS")
        val r = i.insights
        sb.appendLine("${r.reports} reports, ${r.markers.size} markers, ${r.firstDate ?: "?"} to ${r.lastDate ?: "?"}. " +
            "Values are as verified from the lab reports; ranges are the lab's own; labs and methods differ between years.")
        r.systems.forEach { s ->
            sb.appendLine("## ${s.system}")
            s.markers.forEach { sb.appendLine(marker(it)) }
        }

        sb.appendLine().appendLine("# WEARABLE (Fitbit via Health Connect)")
        sb.append(wearable(i.wearable, i.today))

        sb.appendLine().appendLine("# WHAT THE PERSON REPORTED (last 90 days)")
        val since = i.today.minusDays(90)
        val reps = i.reports.filter { it.date == null || !it.date.isBefore(since) }.take(60)
        if (reps.isEmpty()) sb.appendLine("none")
        reps.forEach { sb.appendLine("- ${it.date ?: "date unknown"} ${it.kind}: ${it.detail}") }

        if (i.experiments.isNotEmpty()) {
            sb.appendLine().appendLine("# EXPERIMENTS")
            i.experiments.forEach { e ->
                sb.appendLine("- [${e.status}] ${e.title}: ${e.change}; marker ${e.marker ?: "-"}; started ${e.start}; retest ${e.retest ?: "-"}; " +
                    "baseline ${e.baseline ?: "-"}; latest ${e.latest ?: "-"}")
            }
        }
        if (i.previousSummary != null) {
            sb.appendLine().appendLine("# PREVIOUS REVIEW (${i.previousDate ?: "?"})").appendLine(i.previousSummary)
        }
        return sb.toString()
    }

    private fun regimen(g: AdvisorRegimen) = listOfNotNull(
        g.name, "(${g.kind.lowercase()})",
        listOfNotNull(g.amount, g.unit).joinToString(" ").ifBlank { null },
        g.schedule, g.purpose?.let { "for: $it" }, g.start?.let { "since $it" }, g.stop?.let { "stopped $it" },
    ).joinToString(" ")

    private fun marker(m: MarkerInsight): String {
        val s = m.analysis.series
        val scale = displayScale(s.points)
        val values = s.points.joinToString("; ") { pt ->
            val v = pt.displayValue?.setScale(scale, RoundingMode.HALF_UP)?.toPlainString()?.let { n ->
                (pt.source.value.qualifier?.symbol?.takeIf { it != "=" } ?: "") + n
            } ?: pt.source.value.text
            "${pt.source.drawDate ?: "?"} $v"
        }
        val name = s.analyte?.let { "${it.nameEn} [${it.code}]" } ?: s.displayName
        val flags = listOfNotNull(
            m.range?.let { "lab range ${it.text()} ${m.latest.source.unit ?: ""}".trim() },
            m.outOfRange?.let { "LATEST OUT OF RANGE ${it.side}" },
            m.change?.let { "consistent change ${it.direction.name.lowercase()} ${it.percent.abs()}% over ${it.draws} tests" + if (it.nearLimit) ", near limit" else "" },
            m.note?.let { "person's note: $it" },
        )
        return "- $name (${s.displayUnit ?: "no unit"}): $values" + if (flags.isNotEmpty()) " | " + flags.joinToString(" | ") else ""
    }

    fun wearable(days: List<WearableDay>, today: LocalDate): String {
        val sb = StringBuilder()
        val rows = days.filter { ChronoUnit.DAYS.between(it.date, today) in 0..89 }
        if (rows.none { it.sleepMin != null || it.restingHr != null || it.hrvMs != null || it.steps != null }) {
            return "No watch data in the last 90 days.\n"
        }
        sb.appendLine("Last 90 days. Days without the watch are missing, not zero.")
        fun metric(label: String, pick: (WearableDay) -> Double?, fmt: (Double) -> String) {
            val with = rows.mapNotNull { r -> pick(r)?.let { r.date to it } }
            if (with.isEmpty()) { sb.appendLine("- $label: no data"); return }
            val recent = with.filter { ChronoUnit.DAYS.between(it.first, today) < 30 }.map { it.second }
            val before = with.filter { ChronoUnit.DAYS.between(it.first, today) >= 30 }.map { it.second }
            val weeks = (0 until 13).reversed().mapNotNull { w ->
                val v = with.filter { ChronoUnit.DAYS.between(it.first, today).toInt() / 7 == w }.map { it.second }
                if (v.isEmpty()) null else fmt(v.average())
            }
            sb.appendLine("- $label: data on ${with.size}/90 days; last 30 days avg ${if (recent.isEmpty()) "-" else fmt(recent.average())} (n=${recent.size}); " +
                "days 31-90 avg ${if (before.isEmpty()) "-" else fmt(before.average())} (n=${before.size}); range ${fmt(with.minOf { it.second })}-${fmt(with.maxOf { it.second })}; " +
                "weekly averages oldest to newest: ${weeks.joinToString(", ")}")
        }
        metric("Sleep (hours)", { it.sleepMin?.div(60.0) }) { String.format(java.util.Locale.ROOT, "%.1f", it) }
        metric("Resting heart rate (bpm)", { it.restingHr?.toDouble() }) { it.roundToInt().toString() }
        metric("HRV RMSSD (ms)", { it.hrvMs?.toDouble() }) { it.roundToInt().toString() }
        metric("Steps", { it.steps?.toDouble() }) { it.roundToInt().toString() }
        metric("Exercise (minutes per day with exercise)", { it.workoutsMin?.toDouble() }) { it.roundToInt().toString() }
        metric("SpO2 (%)", { it.spo2 }) { String.format(java.util.Locale.ROOT, "%.1f", it) }
        metric("Breathing rate (per min)", { it.respRate }) { String.format(java.util.Locale.ROOT, "%.1f", it) }
        return sb.toString()
    }

    private fun trim(d: Double) = if (d % 1.0 == 0.0) d.toInt().toString() else d.toString()
}

object AdvisorPrompt {
    private fun lang(he: Boolean) = if (he) "Hebrew (modern, plain, short sentences; keep marker names and units as written, e.g. LDL, ApoB, mg/dL)" else "English"

    fun system(he: Boolean) = """
You are a careful, evidence based health analyst working for one person, inside their private health record app.
You see their lab history, watch data, supplements and medications, notes and reports. Your job is to turn this into
specific, useful guidance for THIS person, not generic advice.

Rules:
- Use only the data given. Quote their own numbers and dates when you make a point. Never invent a value.
- Separate what their data shows from general knowledge, and say how strong the evidence is (strong, moderate, weak).
- Be specific and actionable: what to do, how much, for how long, and how they will know if it worked.
- Supplements: for each one give a verdict and the reason, tied to their labs where possible (e.g. a level already
  high, a marker it affects, a known interaction). Suggest additions only when their data gives a reason.
- Prescription medicines, and any value far outside its range, are decisions for their doctor: say so, and say what
  to ask.
- Lab methods and ranges differ between labs and years; a small difference between two labs may be the method.
- Watch data has gaps (nights without the watch). Missing is not zero. Say when there is too little data.
- Do not diagnose. Do not alarm. Do not pad. No praise.
- Write in ${'$'}LANG. Do not use hyphenated compounds as stylistic connectors.
""".trimIndent()

    fun review(he: Boolean) = system(he).replace("${'$'}LANG", lang(he)) + """

Task: a full review of everything below. Reply with ONE JSON object only, no other text, in this shape:
{
  "summary": "3 to 5 sentences: the overall picture and the one or two things that matter most",
  "findings": [{"title": "...", "detail": "what the data shows and why it matters", "evidence": "the numbers and dates", "strength": "strong|moderate|weak", "priority": "high|medium|low", "action": "what to do"}],
  "supplements": [{"name": "...", "verdict": "keep|adjust|stop|consider", "reason": "...", "action": "dose, timing, or what to check"}],
  "experiments": [{"title": "...", "change": "the one change to make", "marker": "the marker code from the data, e.g. APOB, B12, HRV", "weeks": 12, "measure": "how to judge it"}],
  "nextTests": [{"test": "...", "why": "..."}],
  "doctorQuestions": ["..."],
  "caveats": "what this review cannot tell, in one or two sentences"
}
At most 6 findings, sorted by priority. One entry per current supplement, plus at most 3 to consider. At most 3 experiments.
""".trimIndent()

    fun ask(he: Boolean) = system(he).replace("${'$'}LANG", lang(he)) + """

Task: answer the person's question using the data below. Plain text, no JSON, at most about 200 words. Lead with the
answer, then the reasoning with their numbers. If the data cannot answer it, say what would.
""".trimIndent()
}

@Serializable
data class AdvisorReply(
    val summary: String = "",
    val findings: List<Finding> = emptyList(),
    val supplements: List<SupplementVerdict> = emptyList(),
    val experiments: List<SuggestedExperiment> = emptyList(),
    val nextTests: List<NextTest> = emptyList(),
    val doctorQuestions: List<String> = emptyList(),
    val caveats: String = "",
) {
    @Serializable data class Finding(val title: String = "", val detail: String = "", val evidence: String = "", val strength: String = "",
                                     val priority: String = "medium", val action: String = "")
    @Serializable data class SupplementVerdict(val name: String = "", val verdict: String = "", val reason: String = "", val action: String = "")
    @Serializable data class SuggestedExperiment(val title: String = "", val change: String = "", val marker: String = "", val weeks: Int = 12,
                                                 val measure: String = "")
    @Serializable data class NextTest(val test: String = "", val why: String = "")
}

object AdvisorReplies {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true; coerceInputValues = true; explicitNulls = false }

    /** Reads the JSON object out of a model reply, tolerating code fences and stray text around it. */
    fun parse(text: String): AdvisorReply? {
        val start = text.indexOf('{'); val end = text.lastIndexOf('}')
        if (start < 0 || end <= start) return null
        return try {
            json.decodeFromString(AdvisorReply.serializer(), text.substring(start, end + 1)).let { r ->
                r.copy(findings = r.findings.sortedBy { when (it.priority.lowercase()) { "high" -> 0; "medium" -> 1; else -> 2 } })
            }
        } catch (e: Exception) { null }
    }

    fun encode(r: AdvisorReply): String = json.encodeToString(AdvisorReply.serializer(), r)
}

/** Picks a sensible default model from a provider's list; the user can change it. */
object ModelPicker {
    private fun version(name: String): Double = Regex("""(\d+(?:\.\d+)?)""").find(name.substringAfterLast('/'))?.value?.toDoubleOrNull() ?: 0.0

    /** All usable models, best first: for Gemini, stable Flash, then preview Flash, then Pro, then Flash-Lite. */
    fun ranked(provider: String, names: List<String>): List<String> {
        val bad = listOf("image", "tts", "audio", "embed", "vision", "live", "learnlm", "gemma", "aqa", "robotics", "computer", "veo", "imagen", "nano")
        val usable = names.filter { n -> bad.none { n.lowercase().contains(it) } }
        val preview = { n: String -> n.contains("preview") || n.contains("exp") }
        val byVersion = compareByDescending<String> { version(it) }.thenBy { it.length }
        return when (provider) {
            "gemini" -> {
                val flash = usable.filter { it.contains("flash") && !it.contains("lite") }
                flash.filterNot(preview).sortedWith(byVersion) + flash.filter(preview).sortedWith(byVersion) +
                    usable.filter { it.contains("pro") }.sortedWith(compareBy<String> { if (preview(it)) 1 else 0 }.then(byVersion)) +
                    usable.filter { it.contains("flash") && it.contains("lite") }.sortedWith(compareBy<String> { if (preview(it)) 1 else 0 }.then(byVersion))
            }
            "anthropic" -> usable.filter { it.contains("sonnet") }.sortedWith(byVersion) + usable.filterNot { it.contains("sonnet") }.sortedWith(byVersion)
            else -> usable
        }.distinct()
    }

    fun pick(provider: String, names: List<String>): String? {
        val bad = listOf("image", "tts", "audio", "embed", "vision", "live", "learnlm", "gemma", "aqa", "robotics", "computer", "veo", "imagen", "nano")
        val usable = names.filter { n -> bad.none { n.lowercase().contains(it) } }
        fun best(list: List<String>) = list.sortedWith(compareByDescending<String> { version(it) }.thenBy { if (it.contains("preview") || it.contains("exp")) 1 else 0 }
            .thenBy { it.length }).firstOrNull()
        return when (provider) {
            "gemini" -> best(usable.filter { it.contains("flash") && !it.contains("lite") }) ?: best(usable.filter { it.contains("gemini") })
            "anthropic" -> best(usable.filter { it.contains("sonnet") }) ?: best(usable)
            else -> usable.firstOrNull()
        }
    }
}
