package os.health.app.data

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import os.health.app.vault.Vault
import os.health.core.care.CareItem
import os.health.core.care.CareOrigin
import os.health.core.care.CareSchedule
import os.health.core.labs.Analytes
import os.health.core.labs.DatePrecision
import os.health.core.labs.LabPoint
import os.health.core.labs.LabSeries
import os.health.core.labs.LabValue
import os.health.core.labs.NumberReader
import os.health.core.labs.ParsedNumber
import os.health.core.labs.Qualifier
import os.health.core.labs.SeriesAnalysis
import os.health.core.labs.SeriesAnalyzer
import os.health.core.labs.SeriesBuilder
import os.health.core.voice.EventKind
import os.health.core.voice.ParseResult
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.UUID

/** Review decisions for one extracted row. Each creates a new revision; the old row is kept. */
sealed interface RowDecision {
    data class Accept(val value: String, val qualifier: String, val unit: String?) : RowDecision
    data object TextOnly : RowDecision
    data object Reject : RowDecision
    /** For a conflict: this row supersedes the other rows for the same test and date. */
    data object KeepThisOne : RowDecision
}

data class SavedCapture(val sourceId: String, val eventIds: List<String>, val careItemId: String?, val labels: List<String>)

data class TimelineEntry(
    val id: String,
    val at: ZonedDateTime?,
    val approximate: Boolean,
    val kind: String,
    val title: String,
    val detail: String,
    val sourceId: String?,
    val resultId: String? = null,
    val hasTime: Boolean = false,
)

class Repo(val vault: Vault, val now: () -> Long = System::currentTimeMillis) {
    val training by lazy { TrainingRepo(this) }
    val db get() = vault.db
    val zone: ZoneId get() = ZoneId.of(vault.meta.zone)
    private val json = Json { ignoreUnknownKeys = true }

    // ---------------- labs ----------------

    fun verifiedPoints(): List<LabPoint> {
        val reports = db.labs().allReports().associateBy { it.id }
        return db.labs().allResults().filter { it.reviewState == "VERIFIED" || it.reviewState == "TEXT_ONLY" }.mapNotNull { r ->
            val rep = reports[r.reportId] ?: return@mapNotNull null
            val prec = when (rep.datePrecision) { "day" -> DatePrecision.DAY; "month" -> DatePrecision.MONTH; "year" -> DatePrecision.YEAR; else -> DatePrecision.UNKNOWN }
            val date = rep.collectedOn?.let { when (prec) {
                DatePrecision.DAY -> LocalDate.parse(it)
                DatePrecision.MONTH -> LocalDate.parse("$it-01")
                DatePrecision.YEAR -> LocalDate.parse("$it-01-01")
                else -> null
            } }
            // Names the catalog learned after import are matched on read (exact match only), so older imports benefit too.
            LabPoint(r.id, r.rawName, r.analyteCode ?: Analytes.match(r.rawName)?.code, date, prec, valueOf(r), r.unit, r.specimen, r.method, rep.labName, r.referenceText)
        }
    }

    private fun valueOf(r: LabResultEntity): LabValue {
        if (r.reviewState == "TEXT_ONLY") return LabValue(null, null, r.rawValue)
        val n = r.decimalValue?.let { try { BigDecimal(it) } catch (e: Exception) { null } }
        return if (n != null) LabValue(Qualifier.fromSymbol(r.qualifier) ?: Qualifier.EQ, n, r.rawValue)
        else LabValue(null, null, r.rawValue)
    }

    fun series(): List<LabSeries> = SeriesBuilder.build(verifiedPoints())
    fun analyses(): List<SeriesAnalysis> = series().map { SeriesAnalyzer.analyze(it) }

    // ---------------- advisor ----------------

    fun setting(key: String): String? = db.advisor().setting(key)?.value
    fun putSetting(key: String, value: String) = db.advisor().putSetting(os.health.app.data.SettingEntity(key, vault.id, value, now()))

    fun advisorProfile(): os.health.core.advisor.AdvisorProfile = setting("advisor.profile")?.let {
        try { json.decodeFromString(os.health.core.advisor.AdvisorProfile.serializer(), it) } catch (e: Exception) { null }
    } ?: os.health.core.advisor.AdvisorProfile()

    fun saveAdvisorProfile(p: os.health.core.advisor.AdvisorProfile) = putSetting("advisor.profile", json.encodeToString(os.health.core.advisor.AdvisorProfile.serializer(), p))

    fun advisorReports() = db.advisor().reports()
    fun advisorReport(id: String) = db.advisor().report(id)
    fun latestReview() = advisorReports().firstOrNull { it.kind == "REVIEW" }

    fun saveAdvisorReport(kind: String, provider: String, model: String, question: String?, body: String, contextChars: Int): String {
        val id = java.util.UUID.randomUUID().toString()
        db.advisor().upsertReport(os.health.app.data.AdvisorReportEntity(id, vault.id, kind, now(), provider, model, question, body, contextChars))
        return id
    }

    fun deleteAdvisorReport(id: String) = db.advisor().deleteReport(id)

    data class ExperimentView(val e: os.health.app.data.ExperimentEntity, val markerName: String?, val latest: String?, val latestDate: LocalDate?)

    fun experiments(report: os.health.core.insights.InsightReport = insights()): List<ExperimentView> = db.advisor().experiments().map { e ->
        val m = e.markerKey?.let { k -> report.markers.filter { it.noteKey == k }.maxByOrNull { it.latest.source.drawDate ?: LocalDate.MIN } }
        val start = LocalDate.parse(e.startDate)
        val after = m?.analysis?.series?.points?.filter { p -> p.source.drawDate?.isAfter(start) == true }?.lastOrNull()
        ExperimentView(e, m?.analysis?.series?.displayName, after?.let { valueLine(it, m.analysis.series.displayUnit) }, after?.source?.drawDate)
    }

    private fun valueLine(p: os.health.core.labs.SeriesPoint, unit: String?): String {
        val n = p.displayValue?.stripTrailingZeros()?.toPlainString() ?: return p.source.value.text
        return listOfNotNull((p.source.value.qualifier?.symbol?.takeIf { it != "=" } ?: "") + n, unit).joinToString(" ")
    }

    /** Starts an experiment from a suggestion: records the starting value and a care reminder for the retest. */
    fun startExperiment(title: String, change: String, marker: String?, weeks: Int, hebrew: Boolean): String {
        val report = insights()
        val code = marker?.trim()?.takeIf { it.isNotEmpty() }?.let { mk ->
            os.health.core.labs.Analytes.all.firstOrNull { it.code.equals(mk, true) }?.code ?: os.health.core.labs.Analytes.match(mk)?.code
        }
        val m = code?.let { c -> report.markers.filter { it.noteKey == c }.maxByOrNull { it.latest.source.drawDate ?: LocalDate.MIN } }
        val today = LocalDate.now(zone)
        val retest = today.plusWeeks(weeks.coerceIn(2, 52).toLong())
        val baseline = m?.let { valueLine(it.latest, it.analysis.series.displayUnit) + (it.latest.source.drawDate?.let { d -> " ($d)" } ?: "") }
        val id = java.util.UUID.randomUUID().toString()
        db.advisor().upsertExperiment(os.health.app.data.ExperimentEntity(id, vault.id, title, change, code ?: marker, today.toString(), retest.toString(),
            baseline, "ACTIVE", null, now()))
        addCareItem((if (hebrew) "בדיקה חוזרת לניסוי: " else "Experiment retest: ") + title, retest, CareOrigin.USER_SCHEDULE,
            code?.let { setOf(it) } ?: emptySet())
        return id
    }

    fun endExperiment(id: String, status: String, note: String?) {
        val e = db.advisor().experiment(id) ?: return
        db.advisor().upsertExperiment(e.copy(status = status, resultNote = note?.takeIf { it.isNotBlank() }))
    }

    /** Everything the advisor sees, as plain text. Numbers and dates only; no name or identity numbers. */
    fun advisorContext(): String {
        val today = LocalDate.now(zone)
        val report = insights()
        val regs = regimens().filter { it.status == "ACTIVE" || it.status == "STOPPED" }.map {
            os.health.core.advisor.AdvisorRegimen(it.name, it.kind, it.amount, it.unit, it.schedule, it.startDate, it.stopDate, it.purpose, it.status == "ACTIVE")
        }
        val days = os.health.app.wearable.WearableSummary.daily(db.observations().since(
            today.minusDays(95).atStartOfDay(zone).toInstant().toEpochMilli()), today, 90).map {
            os.health.core.advisor.WearableDay(it.date, it.sleepMin, it.restingHr, it.hrvMs, it.steps, it.workoutsMin, it.spo2, it.respRate)
        }
        val reports = timeline().filter { it.resultId == null }.map { os.health.core.advisor.UserReport(it.at?.toLocalDate(), it.kind, listOf(it.title, it.detail).filter { s -> s.isNotBlank() }.distinct().joinToString(": ")) }
        val exps = experiments(report).map { v ->
            os.health.core.advisor.AdvisorExperiment(v.e.title, v.e.change, v.markerName ?: v.e.markerKey, LocalDate.parse(v.e.startDate),
                v.e.retestDate?.let(LocalDate::parse), v.e.baseline, v.latest, v.e.status)
        }
        val prev = latestReview()
        val prevSummary = prev?.let { os.health.core.advisor.AdvisorReplies.parse(it.body)?.summary }
        val prevDate = prev?.let { java.time.Instant.ofEpochMilli(it.createdAt).atZone(zone).toLocalDate() }
        val base = os.health.core.advisor.AdvisorContext.build(os.health.core.advisor.AdvisorInput(advisorProfile(), report, regs, days, reports, exps, prevSummary, prevDate, today))
        return training.advisorSection()?.let { base + "\n# GYM TRAINING\n" + it } ?: base
    }

    // ---------------- insights ----------------

    fun notes(): Map<String, String> = db.notes().all().associate { it.markerKey to it.text }

    fun saveNote(key: String, text: String) {
        if (text.isBlank()) db.notes().delete(key)
        else db.notes().upsert(os.health.app.data.MarkerNoteEntity(key, vault.id, text.trim(), now()))
    }

    fun regimenRefs(): List<os.health.core.insights.RegimenRef> = regimens()
        .filter { it.status == "ACTIVE" || it.status == "STOPPED" }
        .map { os.health.core.insights.RegimenRef(it.name, it.startDate?.let(LocalDate::parse), it.stopDate?.let(LocalDate::parse), it.status == "ACTIVE") }

    fun insights(): os.health.core.insights.InsightReport = os.health.core.insights.Insights.build(
        analyses(), regimenRefs(), notes(), LocalDate.now(zone),
        reports = db.labs().allReports().count { r -> db.labs().batch(r.batchId)?.state == "COMMITTED" })

    fun reviewQueue(): List<LabResultEntity> =
        db.labs().allResults().filter { it.reviewState == "NEEDS_REVIEW" || it.reviewState == "CONFLICT" }
            .filter { r -> db.labs().batch(db.labs().report(r.reportId)?.batchId ?: "")?.state == "COMMITTED" }

    fun resolve(rowId: String, decision: RowDecision) {
        val dao = db.labs()
        db.runInTransaction {
            val old = dao.result(rowId) ?: return@runInTransaction
            val base = old.copy(id = UUID.randomUUID().toString(), revision = old.revision + 1, supersedes = old.id,
                recordedAt = now(), issues = "")
            when (decision) {
                is RowDecision.Accept -> {
                    require(NumberReader.read(decision.value) is ParsedNumber.Ok) { "not a number" }
                    val v = (NumberReader.read(decision.value) as ParsedNumber.Ok).value.toPlainString()
                    dao.insertResult(base.copy(decimalValue = v, qualifier = decision.qualifier, unit = decision.unit,
                        analyteCode = old.analyteCode ?: Analytes.match(old.rawName)?.code, reviewState = "VERIFIED"))
                }
                RowDecision.TextOnly -> dao.insertResult(base.copy(reviewState = "TEXT_ONLY", decimalValue = null))
                RowDecision.Reject -> dao.insertResult(base.copy(reviewState = "REJECTED"))
                RowDecision.KeepThisOne -> {
                    val report = dao.report(old.reportId)
                    val reports = dao.allReports().associateBy { it.id }
                    val key = old.analyteCode ?: Analytes.normalizeName(old.rawName)
                    dao.allResults().filter { it.id != old.id && it.reviewState in setOf("VERIFIED", "CONFLICT", "NEEDS_REVIEW") &&
                        (it.analyteCode ?: Analytes.normalizeName(it.rawName)) == key &&
                        reports[it.reportId]?.collectedOn == report?.collectedOn }
                        .forEach { dao.updateResult(it.copy(reviewState = "SUPERSEDED")) }
                    dao.insertResult(base.copy(reviewState = if (old.issues.isBlank() || old.issues == "") "VERIFIED" else "NEEDS_REVIEW",
                        issues = old.issues))
                }
            }
            dao.updateResult(old.copy(reviewState = "SUPERSEDED"))
        }
    }

    // ---------------- voice / typed logs ----------------

    fun saveCapture(text: String, parse: ParseResult, capturedAt: ZonedDateTime, recognizer: String, language: String): SavedCapture {
        val sourceId = UUID.randomUUID().toString()
        val ids = mutableListOf<String>()
        var careId: String? = null
        val labels = mutableListOf<String>()
        db.runInTransaction {
            val ev = db.events()
            ev.insertSource(SourceEntity(sourceId, vault.id, if (recognizer == "typed") "TYPED" else "TRANSCRIPT", null, null,
                "text/plain", null, null, now(), capturedAt.zone.id))
            ev.insertTranscript(TranscriptEntity(sourceId, vault.id, text, null, language, capturedAt.toInstant().toEpochMilli(),
                capturedAt.zone.id, parse.parserVersion, recognizer))
            for (e in parse.events) {
                val id = UUID.randomUUID().toString(); ids += id
                val payload = JsonObject(e.payload.filterKeys { it != "_text" }.mapValues { JsonPrimitive(it.value) })
                ev.insertEvent(EventEntity(id, vault.id, sourceId, e.kind.name, e.assertion.name, e.time.at?.toInstant()?.toEpochMilli(),
                    (e.time.at?.zone ?: capturedAt.zone).id, e.time.precision.name, e.time.assumption, payload.toString(),
                    e.span.first, e.span.last + 1, e.subjective, if (e.confirm != null) "NEEDS_CONFIRMATION" else "SAVED",
                    e.confirm?.name, recordedAt = now()))
                labels += e.kind.name
            }
            applyRegimens(sourceId, parse, ids, capturedAt)
            parse.followUp?.let { f ->
                val visitDay = parse.events.firstOrNull { it.kind == EventKind.CARE_VISIT }?.time?.at?.toLocalDate() ?: capturedAt.toLocalDate()
                val due = if (f.monthsAfter != null) CareSchedule.addMonths(visitDay, f.monthsAfter!!) else CareSchedule.addWeeks(visitDay, f.weeksAfter!!)
                careId = UUID.randomUUID().toString()
                // Close an open item of the same kind, then schedule the next one (one reminder, no repeat).
                db.care().all().filter { !it.done && it.title.equals(f.visitType, true) }.forEach { db.care().upsert(it.copy(done = true, recordedAt = now())) }
                db.care().upsert(CareItemEntity(careId!!, vault.id, f.visitType, CareOrigin.USER_SCHEDULE.name, "", due.toString(), null, null,
                    done = false, approved = true, evidenceEventId = ids.firstOrNull(), recordedAt = now(), zone = capturedAt.zone.id))
                labels += "FOLLOW_UP"
            }
        }
        return SavedCapture(sourceId, ids, careId, labels.distinct())
    }

    /** Undo removes the events and any follow-up created by that capture. The transcript stays. */
    fun undoCapture(saved: SavedCapture) {
        db.runInTransaction {
            db.events().setDeletedForSource(saved.sourceId, true)
            saved.careItemId?.let { db.care().delete(it) }
            undoRegimens(saved.sourceId)
        }
    }

    fun deleteEventsOfSource(sourceId: String) = db.events().setDeletedForSource(sourceId, true)

    fun pendingConfirmations(): List<EventEntity> = db.events().allEvents().filter { !it.deleted && it.reviewState == "NEEDS_CONFIRMATION" }

    fun confirmEvent(eventId: String, payloadUpdate: Map<String, String>, shiftDays: Long = 0) {
        val e = db.events().allEvents().firstOrNull { it.id == eventId } ?: return
        val obj = json.parseToJsonElement(e.payloadJson).jsonObject.toMutableMap()
        payloadUpdate.forEach { (k, v) -> obj[k] = JsonPrimitive(v) }
        db.runInTransaction {
            db.events().updateEvent(e.copy(deleted = true))
            val start = e.startAt?.let { ZonedDateTime.ofInstant(Instant.ofEpochMilli(it), ZoneId.of(e.zone)).plusDays(shiftDays).toInstant().toEpochMilli() }
            db.events().insertEvent(e.copy(id = UUID.randomUUID().toString(), payloadJson = JsonObject(obj).toString(), startAt = start,
                reviewState = "SAVED", confirmReason = null, revision = e.revision + 1, supersedes = e.id, recordedAt = now()))
        }
    }

    fun payload(e: EventEntity): Map<String, String> =
        json.parseToJsonElement(e.payloadJson).jsonObject.mapValues { it.value.jsonPrimitive.content }

    // ---------------- supplements and medications ----------------

    fun regimens(): List<RegimenEntity> = db.regimens().all()
    fun activeRegimens() = regimens().filter { it.status == "ACTIVE" }.sortedBy { it.name }
    fun stoppedRegimens() = regimens().filter { it.status == "STOPPED" }.sortedByDescending { it.stopDate ?: "" }
    fun pendingRegimenChanges(): List<EventEntity> = db.events().allEvents()
        .filter { !it.deleted && it.kind == "REGIMEN" && it.reviewState == "NEEDS_CONFIRMATION" }

    private fun findActive(nameKey: String): RegimenEntity? {
        val active = db.regimens().all().filter { it.status == "ACTIVE" }
        return active.firstOrNull { it.nameKey == nameKey }
            ?: active.firstOrNull { it.nameKey.contains(nameKey) || nameKey.contains(it.nameKey) }
    }

    private fun newRegimen(name: String, kind: String, amount: String?, unit: String?, schedule: String?, start: String?, startPrecision: String?,
                           status: String, sourceId: String?, zoneId: String) = RegimenEntity(UUID.randomUUID().toString(), vault.id, name,
        os.health.core.voice.RegimenParser.normalizeName(name), kind, amount, unit, schedule, start, startPrecision, null, null, null, status,
        "REPORTED", sourceId, 1, null, now(), zoneId)

    /** Writes a new revision of [old] and marks [old] superseded. */
    private fun revise(old: RegimenEntity, sourceId: String?, change: (RegimenEntity) -> RegimenEntity): RegimenEntity {
        val next = change(old).copy(id = UUID.randomUUID().toString(), revision = old.revision + 1, supersedes = old.id, sourceId = sourceId, recordedAt = now())
        db.regimens().update(old.copy(status = "SUPERSEDED"))
        db.regimens().insert(next)
        return next
    }

    private fun applyRegimens(sourceId: String, parse: ParseResult, ids: List<String>, capturedAt: ZonedDateTime) {
        parse.events.forEachIndexed { i, e ->
            if (e.kind != EventKind.REGIMEN || e.confirm != null) return@forEachIndexed // changes wait for confirmation
            val p = e.payload
            val name = p["name"] ?: return@forEachIndexed
            val key = os.health.core.voice.RegimenParser.normalizeName(name)
            val day = e.time.at?.toLocalDate()?.toString()
            val prec = e.time.precision.name
            val existing = findActive(key)
            when (p["action"]) {
                "REPORTED", "START" -> if (existing == null) {
                    db.regimens().insert(newRegimen(name, p["kind"] ?: "SUPPLEMENT", p["amount"], p["unit"], p["schedule"],
                        if (p["action"] == "START") day else null, if (p["action"] == "START") prec else null, "ACTIVE", sourceId, capturedAt.zone.id))
                } else if ((p["amount"] != null && p["amount"] != existing.amount) || (p["unit"] != null && p["unit"] != existing.unit) ||
                    (p["schedule"] != null && p["schedule"] != existing.schedule)) {
                    revise(existing, sourceId) { it.copy(amount = p["amount"] ?: it.amount, unit = p["unit"] ?: it.unit,
                        schedule = p["schedule"] ?: it.schedule, confirmation = "REPORTED") }
                }
                "STOP" -> if (existing != null) revise(existing, sourceId) { it.copy(status = "STOPPED", stopDate = day, stopReason = p["reason"]) }
                    else db.regimens().insert(newRegimen(name, p["kind"] ?: "SUPPLEMENT", null, null, null, null, null, "STOPPED", sourceId,
                        capturedAt.zone.id).copy(stopDate = day, stopReason = p["reason"]))
            }
        }
    }

    private fun undoRegimens(sourceId: String) {
        db.regimens().all().filter { it.sourceId == sourceId && it.status != "DELETED" }.forEach { r ->
            db.regimens().update(r.copy(status = "DELETED"))
            r.supersedes?.let { prev -> db.regimens().get(prev)?.let { db.regimens().update(it.copy(status = "ACTIVE")) } }
        }
    }

    /** Applies a reported change after the person confirms it. */
    fun applyRegimenChange(eventId: String) {
        val e = db.events().allEvents().firstOrNull { it.id == eventId } ?: return
        val p = payload(e)
        db.runInTransaction {
            val key = os.health.core.voice.RegimenParser.normalizeName(p["name"] ?: return@runInTransaction)
            val existing = findActive(key)
            if (existing != null) revise(existing, e.sourceId) { it.copy(amount = p["amount"] ?: it.amount, unit = p["unit"] ?: it.unit,
                schedule = p["schedule"] ?: it.schedule, confirmation = "REPORTED") }
            else db.regimens().insert(newRegimen(p["name"]!!, p["kind"] ?: "SUPPLEMENT", p["amount"], p["unit"], p["schedule"], null, null,
                "ACTIVE", e.sourceId, e.zone))
            db.events().updateEvent(e.copy(reviewState = "SAVED", confirmReason = null))
        }
    }

    fun dismissRegimenChange(eventId: String) {
        db.events().allEvents().firstOrNull { it.id == eventId }?.let { db.events().updateEvent(it.copy(reviewState = "SAVED", confirmReason = "DISMISSED")) }
    }

    data class RegimenEdit(val name: String, val kind: String, val amount: String?, val unit: String?, val schedule: String?,
                           val startDate: String?, val purpose: String?, val checkedAgainstLabel: Boolean)

    fun saveRegimen(id: String?, edit: RegimenEdit) {
        db.runInTransaction {
            val old = id?.let { db.regimens().get(it) }
            if (old == null) db.regimens().insert(newRegimen(edit.name, edit.kind, edit.amount, edit.unit, edit.schedule, edit.startDate,
                edit.startDate?.let { "DAY" }, "ACTIVE", null, vault.meta.zone).copy(purpose = edit.purpose,
                confirmation = if (edit.checkedAgainstLabel) "CONFIRMED" else "REPORTED"))
            else revise(old, null) { it.copy(name = edit.name, nameKey = os.health.core.voice.RegimenParser.normalizeName(edit.name), kind = edit.kind,
                amount = edit.amount, unit = edit.unit, schedule = edit.schedule, startDate = edit.startDate,
                startPrecision = edit.startDate?.let { d -> if (d == old.startDate) old.startPrecision else "DAY" }, purpose = edit.purpose,
                confirmation = if (edit.checkedAgainstLabel) "CONFIRMED" else "REPORTED") }
        }
    }

    fun stopRegimen(id: String, date: LocalDate, reason: String?) {
        db.runInTransaction { db.regimens().get(id)?.let { revise(it, null) { r -> r.copy(status = "STOPPED", stopDate = date.toString(), stopReason = reason) } } }
    }

    fun deleteRegimen(id: String) { db.regimens().get(id)?.let { db.regimens().update(it.copy(status = "DELETED")) } }

    // ---------------- care ----------------

    fun addCareItem(title: String, due: LocalDate?, origin: CareOrigin, requiredAnalytes: Set<String> = emptySet()): String {
        val id = UUID.randomUUID().toString()
        db.care().upsert(CareItemEntity(id, vault.id, title, origin.name, requiredAnalytes.joinToString(","), due?.toString(), null, null,
            false, approved = due != null, evidenceEventId = null, recordedAt = now(), zone = vault.meta.zone))
        return id
    }

    fun toCore(c: CareItemEntity) = CareItem(c.id, c.title, CareOrigin.valueOf(c.origin),
        c.requiredAnalytes.split(',').filter { it.isNotBlank() }.toSet(), c.due?.let(LocalDate::parse), c.recurrenceMonths,
        c.snoozedUntil?.let(LocalDate::parse), c.done, c.approved)

    fun snooze(id: String, until: LocalDate) { db.care().item(id)?.let { db.care().upsert(it.copy(snoozedUntil = until.toString())) } }
    fun complete(id: String) { db.care().item(id)?.let { db.care().upsert(it.copy(done = true)) } }

    // ---------------- timeline and search ----------------

    fun timeline(): List<TimelineEntry> {
        val out = mutableListOf<TimelineEntry>()
        val transcripts = db.events().allTranscripts().associateBy { it.sourceId }
        for (e in db.events().allEvents().filter { !it.deleted }) {
            val p = payload(e)
            val t = transcripts[e.sourceId]
            out += TimelineEntry(e.id, e.startAt?.let { ZonedDateTime.ofInstant(Instant.ofEpochMilli(it), ZoneId.of(e.zone)) },
                e.precision == "APPROXIMATE_DAY" || e.precision == "UNKNOWN", e.kind, e.kind,
                t?.original?.let { safeSub(it, e.spanStart, e.spanEnd) } ?: p.entries.joinToString { "${it.key}: ${it.value}" },
                e.sourceId, hasTime = e.precision == "MINUTE" || e.precision == "HOUR")
        }
        val reports = db.labs().allReports()
        val committed = db.labs().allBatches().filter { it.state == "COMMITTED" }.map { it.id }.toSet()
        for (r in reports.filter { it.batchId in committed }) {
            val rows = db.labs().allResults().count { it.reportId == r.id && it.reviewState == "VERIFIED" }
            val date = r.collectedOn?.let { if (r.datePrecision == "day") LocalDate.parse(it) else null }
            out += TimelineEntry(r.id, date?.atStartOfDay(zone), r.datePrecision != "day", "LAB_REPORT",
                r.labName ?: "Lab report", "${r.labName ?: ""} · $rows ✓", r.sourceId)
        }
        for (p in db.training().programs()) {
            val n = db.training().exercises(p.id).size
            out += TimelineEntry("program:" + p.id, LocalDate.parse(p.startDate).atStartOfDay(zone), false, "TRAINING_PROGRAM",
                "Training program", "A/B · $n · ${p.startDate} – ${p.endDate}", null)
            p.reviewJson?.let { os.health.core.training.TrainingJson.endReview(it) }?.let { r ->
                out += TimelineEntry("programreview:" + p.id, LocalDate.parse(p.endDate).atStartOfDay(zone), false, "TRAINING_REVIEW",
                    "Training program review", r.summary, null)
            }
        }
        return out.sortedWith(compareByDescending<TimelineEntry> { it.at?.toInstant() ?: Instant.EPOCH })
    }

    private fun safeSub(s: String, a: Int, b: Int) = if (a in 0..b && b <= s.length) s.substring(a, b) else s

    data class Hit(val title: String, val detail: String, val sourceId: String?, val resultId: String?, val date: String?)

    /** Factual search. Writes nothing. */
    fun search(query: String): List<Hit> {
        val q = Analytes.normalizeName(query)
        if (q.isBlank()) return emptyList()
        val words = q.split(' ').filter { it.length > 1 }
        fun matches(s: String) = Analytes.normalizeName(s).let { n -> words.all { n.contains(it) } }
        val hits = mutableListOf<Hit>()
        val reports = db.labs().allReports().associateBy { it.id }
        val analyteHit = Analytes.match(query)
        db.labs().allResults().filter { it.reviewState == "VERIFIED" || it.reviewState == "TEXT_ONLY" }
            .filter { matches(it.rawRow) || matches(it.rawName) || (analyteHit != null && it.analyteCode == analyteHit.code) }
            .forEach { r -> val rep = reports[r.reportId]
                hits += Hit(r.rawName, r.rawRow, rep?.sourceId, r.id, rep?.collectedOn) }
        val transcripts = db.events().allTranscripts()
        transcripts.filter { matches(it.original) }.forEach { t ->
            hits += Hit(t.original.take(60), t.original, t.sourceId, null,
                ZonedDateTime.ofInstant(Instant.ofEpochMilli(t.capturedAt), ZoneId.of(t.zone)).toLocalDate().toString())
        }
        return hits.sortedByDescending { it.date ?: "" }
    }
}
