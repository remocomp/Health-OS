package os.health.core.training

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.temporal.ChronoUnit

/**
 * Training tab logic that needs no Android: reading a program, comparing two checkpoints honestly, and the words sent
 * to the AI. Programs are always A/B and always the user's own; nothing here generates or changes a program.
 */

@Serializable
data class DraftExercise(val name: String = "", val sets: String? = null, val reps: String? = null, val weightKg: String? = null, val notes: String? = null)

@Serializable
data class ProgramDraft(val a: List<DraftExercise> = emptyList(), val b: List<DraftExercise> = emptyList()) {
    val isEmpty get() = a.isEmpty() && b.isEmpty()
}

object ProgramText {
    private val header = Regex("""^\s*(?:workout|day|training|treino|dia|אימון|יום)?\s*[-:#]?\s*([AaBbאב])\s*[:.)\-]?\s*$""", RegexOption.IGNORE_CASE)
    private val headerPrefix = Regex("""^\s*(?:workout|day|training|treino|dia|אימון|יום)\s*[-:#]?\s*([AaBbאב])\b[:.)\-]?\s*(.*)$""", RegexOption.IGNORE_CASE)
    private val setsReps = Regex("""(\d+)\s*[x×X\*]\s*(\d+(?:\s*[-–]\s*\d+)?)""")
    private val weight = Regex("""(\d+(?:[.,]\d+)?)\s*(?:kg|kgs|ק"ג|קג|ק״ג|קילו)""", RegexOption.IGNORE_CASE)

    /** A plain local reader for pasted text, used when no AI is connected or the AI fails. */
    fun parse(text: String): ProgramDraft {
        val a = mutableListOf<DraftExercise>(); val b = mutableListOf<DraftExercise>()
        var cur: MutableList<DraftExercise>? = null
        for (raw in text.lines()) {
            val line = raw.trim().trimStart('-', '•', '*', '·').trim()
            if (line.isBlank()) continue
            val h = header.matchEntire(line) ?: headerPrefix.matchEntire(line)
            if (h != null) {
                cur = if (h.groupValues[1].lowercase() in setOf("a", "א")) a else b
                val rest = h.groupValues.getOrNull(2)?.trim().orEmpty()
                if (rest.isEmpty() || !setsReps.containsMatchIn(rest)) continue
            }
            val target = cur ?: a.also { cur = a }
            val sr = setsReps.find(line)
            val w = weight.find(line)
            var name = line
            sr?.let { name = name.replace(it.value, " ") }
            w?.let { name = name.replace(it.value, " ") }
            name = name.replace(Regex("""\s+"""), " ").trim(' ', '-', ':', ',', '|', '–')
            if (name.isEmpty() || name.none { it.isLetter() }) continue
            target += DraftExercise(name, sr?.groupValues?.get(1), sr?.groupValues?.get(2)?.replace(" ", ""), w?.groupValues?.get(1)?.replace(',', '.'), null)
        }
        return ProgramDraft(a, b)
    }
}

/** A weight and reps at one checkpoint. RIR 4 means "4 or more". */
data class Measure(val weightKg: BigDecimal?, val reps: Int?, val rir: Int?)

enum class ChangeKind { WEIGHT, REPS, SAME, BOTH_SHOWN, MISSING }

data class Change(val kind: ChangeKind, val delta: BigDecimal?, val effortDiffers: Boolean)

object Compare {
    /**
     * Improvement is stated only when one thing changed: the weight at the same reps, or the reps at the same weight.
     * Anything else shows both measurements without a verdict. A difference of 2 or more in RIR flags the comparison.
     */
    fun compare(start: Measure?, end: Measure?): Change {
        if (start == null || end == null || start.reps == null || end.reps == null) return Change(ChangeKind.MISSING, null, false)
        val effort = start.rir != null && end.rir != null && kotlin.math.abs(start.rir.coerceAtMost(4) - end.rir.coerceAtMost(4)) >= 2
        val sw = start.weightKg; val ew = end.weightKg
        if ((sw == null) != (ew == null)) return Change(ChangeKind.BOTH_SHOWN, null, effort)
        val sameWeight = sw == null || sw.compareTo(ew) == 0
        return when {
            sameWeight && start.reps == end.reps -> Change(ChangeKind.SAME, BigDecimal.ZERO, effort)
            sameWeight -> Change(ChangeKind.REPS, BigDecimal(end.reps - start.reps), effort)
            start.reps == end.reps -> Change(ChangeKind.WEIGHT, ew!!.subtract(sw).stripTrailingZeros().let { if (it.scale() < 0) it.setScale(0) else it }, effort)
            else -> Change(ChangeKind.BOTH_SHOWN, null, effort)
        }
    }
}

object Progression {
    /** The last date the working weight went up, from the passive history of weight edits. */
    fun lastIncrease(history: List<Pair<LocalDate, BigDecimal>>): LocalDate? {
        val sorted = history.sortedBy { it.first }
        var last: LocalDate? = null
        for (i in 1 until sorted.size) if (sorted[i].second > sorted[i - 1].second) last = sorted[i].first
        return last
    }

    /** 1-based program week of a date. */
    fun week(start: LocalDate, date: LocalDate): Int = (ChronoUnit.DAYS.between(start, date) / 7).toInt() + 1

    fun mean(values: List<BigDecimal>): BigDecimal? =
        if (values.isEmpty()) null else values.fold(BigDecimal.ZERO, BigDecimal::add).divide(BigDecimal(values.size), 1, RoundingMode.HALF_UP)
}

@Serializable
data class ProgramAnalysis(val top: List<Item> = emptyList(), val details: List<Section> = emptyList()) {
    @Serializable data class Item(val title: String = "", val detail: String = "")
    @Serializable data class Section(val title: String = "", val text: String = "")
}

@Serializable
data class EndReview(val summary: String = "", val considerations: List<String> = emptyList())

object TrainingJson {
    val json = Json { ignoreUnknownKeys = true; isLenient = true; coerceInputValues = true; explicitNulls = false }
    private fun obj(text: String): String? { val s = text.indexOf('{'); val e = text.lastIndexOf('}'); return if (s < 0 || e <= s) null else text.substring(s, e + 1) }
    fun draft(text: String): ProgramDraft? = obj(text)?.let { try { json.decodeFromString(ProgramDraft.serializer(), it) } catch (e: Exception) { null } }
    fun analysis(text: String): ProgramAnalysis? = obj(text)?.let { try { json.decodeFromString(ProgramAnalysis.serializer(), it) } catch (e: Exception) { null } }
    fun endReview(text: String): EndReview? = obj(text)?.let { try { json.decodeFromString(EndReview.serializer(), it) } catch (e: Exception) { null } }
}

object TrainingPrompt {
    private fun lang(he: Boolean) = if (he) "Hebrew (plain, short sentences; keep exercise names as the program writes them)" else "English"

    fun extract() = """
You read a gym training program from a photo, PDF or text and transcribe it. The program is always split into
workout A and workout B. Transcribe what is written: do not add, remove, reorder or improve exercises, and do not
guess numbers that are not written. Weights in kg as written (convert only if the program says lb, then note it).
Reply with ONE JSON object only:
{"a":[{"name":"...","sets":"3","reps":"8-10","weightKg":"90","notes":"..."}],"b":[...]}
Use null for anything not written. If the program is not split, put everything in "a".
""".trimIndent()

    fun analysis(he: Boolean) = """
You are an experienced strength coach reviewing ONE person's own A/B gym program. Never write a new program and never
replace it; point out what matters. Use the person's context below (other sports, injuries, pain reports, recovery).
Assume the person trains A and B alternately on the days given in the context (if not given, assume 3 sessions a week).
Evaluate: weekly hard sets per muscle group, upper/lower balance, push/pull balance, redundant exercises, neglected
muscle groups, estimated session duration (with 2 minute rests), recovery needs, compatibility with other activities,
relevant injuries and pain, and the few improvements most worth making.
Write in ${lang(he)}. Do not use hyphenated compounds as stylistic connectors. No praise.
Reply with ONE JSON object only:
{"top":[{"title":"...","detail":"..."}],"details":[{"title":"Volume per muscle group","text":"..."},{"title":"...","text":"..."}]}
At most 3 items in "top", the most important first.
""".trimIndent()

    fun endReview(he: Boolean) = """
You write the end review of ONE person's three month gym program. The numbers below are already computed; use them as
given and do not recompute or invent any. Say what worked, what did not progress, what the pain reports and recovery
data suggest, and the most important considerations for the next program. Never write the next program.
Write in ${lang(he)}. Short. No praise. Do not use hyphenated compounds as stylistic connectors.
Reply with ONE JSON object only: {"summary":"3 to 5 sentences","considerations":["...","..."]} with at most 5 considerations.
""".trimIndent()
}
