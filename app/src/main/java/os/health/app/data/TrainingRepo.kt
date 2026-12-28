package os.health.app.data

import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import os.health.core.training.Change
import os.health.core.training.Compare
import os.health.core.training.Measure
import os.health.core.training.ProgramDraft
import os.health.core.training.Progression
import java.math.BigDecimal
import java.time.LocalDate
import java.time.ZonedDateTime
import java.util.UUID

/** Training tab storage on top of the vault. Programs are the user's own; nothing here writes a program by itself. */
class TrainingRepo(private val repo: Repo) {
    private val db get() = repo.db
    private val t get() = db.training()
    private fun id() = UUID.randomUUID().toString()
    private fun today() = LocalDate.now(repo.zone)

    data class ExerciseRow(val e: TrainingExerciseEntity, val start: TrainingMeasureEntity?, val end: TrainingMeasureEntity?, val change: Change,
                           val lastIncrease: LocalDate?)

    data class ProgramView(
        val program: TrainingProgramEntity,
        val exercises: List<TrainingExerciseEntity>,
        val start: TrainingCheckpointEntity?,
        val end: TrainingCheckpointEntity?,
        val rows: List<ExerciseRow>,
        val pain: List<PainReport>,
    ) {
        val week get() = Progression.week(LocalDate.parse(program.startDate), LocalDate.now()).coerceAtLeast(1)
        val totalWeeks get() = (java.time.temporal.ChronoUnit.DAYS.between(LocalDate.parse(program.startDate), LocalDate.parse(program.endDate)) / 7).toInt()
        val endDue get() = !LocalDate.now().isBefore(LocalDate.parse(program.endDate))
    }

    data class PainReport(val id: String, val at: ZonedDateTime?, val exercise: String, val severity: String, val location: String?, val note: String?)

    fun active(): TrainingProgramEntity? = t.programs().firstOrNull { it.status == "ACTIVE" }
    fun programs() = t.programs()

    fun view(programId: String): ProgramView? {
        val p = t.program(programId) ?: return null
        val ex = t.exercises(programId)
        val cps = t.checkpoints(programId)
        val start = cps.firstOrNull { it.kind == "START" }; val end = cps.firstOrNull { it.kind == "END" }
        val sm = start?.let { t.measures(it.id).associateBy { m -> m.exerciseId } } ?: emptyMap()
        val em = end?.let { t.measures(it.id).associateBy { m -> m.exerciseId } } ?: emptyMap()
        val rows = ex.map { e ->
            val s = sm[e.id]; val en = em[e.id]
            ExerciseRow(e, s, en, Compare.compare(s?.toMeasure(), en?.toMeasure()),
                Progression.lastIncrease(t.weights(e.id).map { LocalDate.parse(it.date) to BigDecimal(it.weightKg) }))
        }
        return ProgramView(p, ex, start, end, rows, pain(programId))
    }

    private fun TrainingMeasureEntity.toMeasure() = Measure(weightKg?.let { BigDecimal(it) }, reps, rir)

    /** Saves a new program and retires the current one (kept, with its summary, in the timeline). */
    fun saveProgram(draft: ProgramDraft, start: LocalDate, sourceText: String?): String {
        active()?.let { t.upsertProgram(it.copy(status = "REPLACED")) }
        val pid = id()
        t.upsertProgram(TrainingProgramEntity(pid, repo.vault.id, start.toString(), start.plusMonths(3).toString(), "ACTIVE", sourceText, null, null, null, repo.now()))
        listOf("A" to draft.a, "B" to draft.b).forEach { (day, list) ->
            list.filter { it.name.isNotBlank() }.forEachIndexed { i, d ->
                val w = d.weightKg?.replace(',', '.')?.trim()?.takeIf { it.toBigDecimalOrNull() != null }
                val eid = id()
                t.upsertExercise(TrainingExerciseEntity(eid, repo.vault.id, pid, day, i, d.name.trim(), d.sets?.trim()?.ifBlank { null }, d.reps?.trim()?.ifBlank { null }, w, d.notes?.trim()?.ifBlank { null }))
                if (w != null) t.addWeight(TrainingWeightEntity(id(), repo.vault.id, eid, start.toString(), w, repo.now()))
            }
        }
        return pid
    }

    fun setStartDate(programId: String, start: LocalDate) {
        val p = t.program(programId) ?: return
        t.upsertProgram(p.copy(startDate = start.toString(), endDate = start.plusMonths(3).toString()))
    }

    /** The working weight changed on the main screen: update it and keep the dated history, with no extra entry. */
    fun updateWeight(exerciseId: String, kg: String?) {
        val e = t.exercise(exerciseId) ?: return
        val w = kg?.replace(',', '.')?.trim()?.takeIf { it.toBigDecimalOrNull() != null }
        if (w == e.weightKg) return
        t.upsertExercise(e.copy(weightKg = w))
        if (w != null) t.addWeight(TrainingWeightEntity(id(), repo.vault.id, exerciseId, today().toString(), w, repo.now()))
    }

    fun checkpoint(programId: String, kind: String): Pair<TrainingCheckpointEntity, Map<String, TrainingMeasureEntity>> {
        val c = t.checkpoints(programId).firstOrNull { it.kind == kind }
            ?: TrainingCheckpointEntity("$programId:$kind", repo.vault.id, programId, kind, today().toString(), null, null, null, null, null, null, repo.now())
        return c to t.measures(c.id).associateBy { it.exerciseId }
    }

    fun saveCheckpoint(c: TrainingCheckpointEntity, measures: List<TrainingMeasureEntity>) {
        t.upsertCheckpoint(c.copy(updatedAt = repo.now()))
        measures.forEach { t.upsertMeasure(it.copy(id = "${c.id}:${it.exerciseId}", checkpointId = c.id, vaultId = repo.vault.id)) }
        if (c.kind == "END") t.program(c.programId)?.let { p -> if (p.status == "ACTIVE" && t.measures(c.id).any { it.reps != null }) t.upsertProgram(p.copy(status = "ENDED")) }
    }

    /** Stores a progress photo encrypted in the vault, as a source, so backups carry it. Returns its source id. */
    fun savePhoto(bytes: ByteArray, mime: String?, replace: String?): String {
        replace?.let { old -> db.labs().allSources().firstOrNull { it.id == old }?.blobId?.let(repo.vault::deleteBlob); t.deleteSource(old) }
        val sid = id()
        val blob = repo.vault.putBlob(sid, bytes)
        db.events().insertSource(SourceEntity(sid, repo.vault.id, "PHOTO", os.health.core.crypto.VaultCrypto.sha256Hex(bytes), blob, mime ?: "image/jpeg", null, null, repo.now(), repo.zone.id))
        return sid
    }

    fun photo(sourceId: String?): ByteArray? = sourceId?.let { sid -> db.labs().allSources().firstOrNull { it.id == sid }?.blobId?.let { repo.vault.getBlob(sid, it) } }

    /** A pain report becomes a symptom event in the existing timeline, tied to the exercise and program. */
    fun logPain(programId: String, exercise: String, severity: String, location: String?, note: String?) {
        val sid = id()
        db.events().insertSource(SourceEntity(sid, repo.vault.id, "TYPED", null, null, null, null, null, repo.now(), repo.zone.id))
        val payload = buildJsonObject {
            put("symptom", when (severity) { "STOPPED" -> "stopped because of pain"; "PAIN" -> "pain"; else -> "discomfort" })
            put("exercise", exercise); put("severity", severity); put("program", programId)
            location?.let { put("location", it) }; note?.takeIf { it.isNotBlank() }?.let { put("note", it.trim()) }
            put("origin", "training")
        }
        db.events().insertEvent(EventEntity(id(), repo.vault.id, sid, "SYMPTOM", "OCCURRED", repo.now(), repo.zone.id, "MINUTE", null,
            payload.toString(), 0, 0, true, "SAVED", null, recordedAt = repo.now()))
    }

    fun pain(programId: String?): List<PainReport> = db.events().allEvents().filter { !it.deleted && it.kind == "SYMPTOM" }.mapNotNull { e ->
        val p = repo.payload(e)
        if (p["origin"] != "training" || (programId != null && p["program"] != programId)) return@mapNotNull null
        PainReport(e.id, e.startAt?.let { ZonedDateTime.ofInstant(java.time.Instant.ofEpochMilli(it), java.time.ZoneId.of(e.zone)) },
            p["exercise"].orEmpty(), p["severity"] ?: "DISCOMFORT", p["location"], p["note"])
    }.sortedByDescending { it.at }

    fun saveAnalysis(programId: String, json: String, model: String) { t.program(programId)?.let { t.upsertProgram(it.copy(analysisJson = json, analysisModel = model)) } }
    fun saveReview(programId: String, json: String) { t.program(programId)?.let { t.upsertProgram(it.copy(reviewJson = json)) } }

    fun programText(programId: String): String = t.exercises(programId).groupBy { it.day }.toSortedMap().entries.joinToString("\n") { (day, list) ->
        "Workout $day:\n" + list.joinToString("\n") { e -> "- ${e.name}: " + listOfNotNull(e.sets?.let { "$it sets" }, e.reps?.let { "$it reps" }, e.weightKg?.let { "$it kg" }, e.notes).joinToString(", ") }
    }

    /** The person's context for the program analysis: profile, pain and other symptoms, and recovery data. */
    fun analysisContext(programId: String): String {
        val prof = repo.advisorProfile()
        val sb = StringBuilder()
        sb.appendLine("# PROGRAM").appendLine(programText(programId))
        sb.appendLine().appendLine("# PERSON")
        sb.appendLine(listOfNotNull(prof.birthYear?.let { "age about ${today().year - it}" }, prof.sex, prof.heightCm?.let { "$it cm" }, prof.weightKg?.let { "$it kg" }).joinToString(", ").ifBlank { "not given" })
        prof.training?.let { sb.appendLine("Training and other sports: $it") }
        prof.goals?.let { sb.appendLine("Goals: $it") }
        prof.other?.let { sb.appendLine("Other: $it") }
        sb.appendLine().appendLine("# PAIN AND SYMPTOMS (last 180 days)")
        val since = today().minusDays(180)
        val events = repo.timeline().filter { it.kind == "SYMPTOM" && (it.at?.toLocalDate()?.isAfter(since) ?: false) }
        if (events.isEmpty()) sb.appendLine("none recorded")
        events.take(40).forEach { sb.appendLine("- ${it.at?.toLocalDate()}: ${it.detail}") }
        return sb.toString()
    }

    /** Training facts for the advisor's full review. */
    fun advisorSection(): String? {
        val p = active() ?: programs().firstOrNull() ?: return null
        val v = view(p.id) ?: return null
        val sb = StringBuilder()
        sb.appendLine("Program ${p.startDate} to ${p.endDate} (${p.status.lowercase()}), week ${v.week} of ${v.totalWeeks}.")
        sb.appendLine(programText(p.id))
        v.rows.filter { it.lastIncrease != null }.forEach { sb.appendLine("- ${it.e.name}: working weight last increased ${it.lastIncrease}") }
        fun cp(c: TrainingCheckpointEntity?, label: String) {
            if (c == null) return
            val w = Progression.mean(c.bodyWeights.orEmpty().split(',').mapNotNull { it.trim().toBigDecimalOrNull() })
            sb.appendLine("$label ${c.date}: " + listOfNotNull(w?.let { "body weight $it kg (avg)" }, c.bodyFatPct?.let { "body fat $it%" },
                c.muscle?.let { "muscle $it ${c.muscleUnit ?: "kg"}" }, c.waistCm?.let { "waist $it cm" }).joinToString(", "))
            t.measures(c.id).forEach { m -> v.exercises.firstOrNull { it.id == m.exerciseId }?.let { e ->
                sb.appendLine("  - ${e.name}: ${m.weightKg ?: "bodyweight"} kg x ${m.reps ?: "?"}" + (m.rir?.let { " RIR ${if (it >= 4) "4+" else it}" } ?: ""))
            } }
        }
        cp(v.start, "Start checkpoint"); cp(v.end, "End checkpoint")
        if (v.pain.isNotEmpty()) sb.appendLine("Pain reported during this program: " + v.pain.joinToString("; ") { "${it.at?.toLocalDate()} ${it.exercise} ${it.severity.lowercase()}" + (it.location?.let { l -> " ($l)" } ?: "") })
        return sb.toString()
    }

    /** The computed end-of-program facts, as text for the AI and for the doctor-style summary. */
    fun endFacts(programId: String): String {
        val v = view(programId) ?: return ""
        val sb = StringBuilder()
        sb.appendLine("Program ${v.program.startDate} to ${v.program.endDate}.")
        v.rows.forEach { r ->
            val s = r.start?.let { "${it.weightKg ?: "bw"}x${it.reps ?: "?"}" } ?: "-"
            val e = r.end?.let { "${it.weightKg ?: "bw"}x${it.reps ?: "?"}" } ?: "-"
            val c = when (r.change.kind) {
                os.health.core.training.ChangeKind.WEIGHT -> "${r.change.delta} kg"
                os.health.core.training.ChangeKind.REPS -> "${r.change.delta} reps"
                os.health.core.training.ChangeKind.SAME -> "no change"
                os.health.core.training.ChangeKind.BOTH_SHOWN -> "not directly comparable"
                os.health.core.training.ChangeKind.MISSING -> "missing"
            } + (if (r.change.effortDiffers) " (effort differs)" else "") + (r.lastIncrease?.let { ", weight last raised $it" } ?: "")
            sb.appendLine("- ${r.e.day} ${r.e.name}: start $s, end $e: $c")
        }
        fun body(c: TrainingCheckpointEntity?) = c?.let { listOfNotNull(Progression.mean(it.bodyWeights.orEmpty().split(',').mapNotNull { x -> x.trim().toBigDecimalOrNull() })?.let { w -> "weight $w kg" },
            it.bodyFatPct?.let { f -> "fat $f%" }, it.muscle?.let { m -> "muscle $m ${it.muscleUnit ?: "kg"}" }, it.waistCm?.let { w -> "waist $w cm" }).joinToString(", ") } ?: "-"
        sb.appendLine("Body start: ${body(v.start)}").appendLine("Body end: ${body(v.end)}")
        sb.appendLine("Pain reports: " + (v.pain.joinToString("; ") { "${it.at?.toLocalDate()} ${it.exercise} ${it.severity.lowercase()}" + (it.location?.let { l -> " $l" } ?: "") }.ifBlank { "none" }))
        return sb.toString()
    }

    data class SleepFacts(val nights: Int, val sleepH: Double?, val hrv: Double?, val rhr: Double?, val beforeNights: Int, val beforeSleepH: Double?, val beforeHrv: Double?, val beforeRhr: Double?)

    /** Watch data during the program against the 90 days before it. Only nights with data count. */
    fun sleepFacts(programId: String): SleepFacts? {
        val p = t.program(programId) ?: return null
        val start = LocalDate.parse(p.startDate); val end = minOf(LocalDate.parse(p.endDate), today())
        if (end.isBefore(start)) return null
        val obs = db.observations().since(start.minusDays(95).atStartOfDay(repo.zone).toInstant().toEpochMilli())
        val during = os.health.app.wearable.WearableSummary.daily(obs, end, (java.time.temporal.ChronoUnit.DAYS.between(start, end) + 1).toInt())
        val before = os.health.app.wearable.WearableSummary.daily(obs, start.minusDays(1), 90)
        fun avg(l: List<Int?>) = l.filterNotNull().takeIf { it.isNotEmpty() }?.average()
        val f = SleepFacts(during.count { it.sleepMin != null }, avg(during.map { it.sleepMin })?.div(60), avg(during.map { it.hrvMs }), avg(during.map { it.restingHr }),
            before.count { it.sleepMin != null }, avg(before.map { it.sleepMin })?.div(60), avg(before.map { it.hrvMs }), avg(before.map { it.restingHr }))
        return if (f.nights >= 10) f else null
    }
}
