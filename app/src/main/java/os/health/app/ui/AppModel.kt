package os.health.app.ui

import android.app.Application
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import os.health.app.backup.Archive
import os.health.app.care.Reminders
import os.health.app.data.Repo
import os.health.app.data.RowDecision
import os.health.app.data.SavedCapture
import os.health.app.importer.LabImporter
import os.health.app.importer.StageResult
import os.health.app.vault.Vault
import os.health.app.voice.MemoryRecorder
import os.health.app.voice.Speech
import os.health.app.voice.SpeechModel
import os.health.app.voice.SpeechModels
import os.health.app.voice.WhisperEngine
import os.health.core.care.CareOrigin
import os.health.core.voice.EnglishParser
import os.health.core.voice.ParseResult
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

sealed interface Route {
    data object Home : Route
    data object Health : Route
    data object Timeline : Route
    data object Ask : Route
    data object Labs : Route
    data class Series(val key: String) : Route
    data object ReviewList : Route
    data class Review(val rowId: String) : Route
    data class Source(val sourceId: String, val page: Int, val quote: String?) : Route
    data class ImportPreview(val batchId: String) : Route
    data object Prevention : Route
    data object Settings : Route
    data object VisitSummary : Route
    data object Supplements : Route
    data class RegimenEdit(val id: String?) : Route
    data object SleepFitness : Route
    data object Advisor : Route
    data object AdvisorSetup : Route
    data object AdvisorPreview : Route
    data object AdvisorAsk : Route
    data class AdvisorReport(val id: String) : Route
    data object Training : Route
    data object TrainingUpload : Route
    data object TrainingEdit : Route
    data class TrainingCheckpoint(val programId: String, val kind: String) : Route
    data class TrainingReview(val programId: String) : Route
}

sealed interface VaultState {
    data object Loading : VaultState
    data object None : VaultState
    data class NewCode(val code: String) : VaultState      // show once, then test it
    data object Locked : VaultState
    data class Ready(val repo: Repo) : VaultState
    data class Failed(val message: String) : VaultState
}

/**
 * UI state that may be set from background work. Writes are always applied on the main thread, so
 * Compose reliably sees them (background writes to plain snapshot state were missed at start-up).
 */
class MainState<T>(initial: T) {
    private val inner = mutableStateOf(initial)
    private val main = android.os.Handler(android.os.Looper.getMainLooper())
    operator fun getValue(thisRef: Any?, p: kotlin.reflect.KProperty<*>): T = inner.value
    operator fun setValue(thisRef: Any?, p: kotlin.reflect.KProperty<*>, v: T) {
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) inner.value = v else main.post { inner.value = v }
    }
}

class AppModel(app: Application) : AndroidViewModel(app) {
    var state by MainState<VaultState>(VaultState.Loading); private set
    var hebrew by MainState(true); private set
    val stack = mutableStateListOf<Route>(Route.Home)
    /** Bumped after every write so screens re-read. */
    var version by MainState(0); private set
    var lastSaved by MainState<Pair<SavedCapture, ParseResult>?>(null)
    var message by MainState<String?>(null)
    var busy by MainState(false)

    private var vault: Vault? = null
    val repo get() = (state as? VaultState.Ready)?.repo
    val route get() = stack.last()
    val speech = Speech(app)
    val whisper = WhisperEngine(app)
    val recorder = MemoryRecorder()
    val hc = os.health.app.wearable.HealthConnectSync(app)
    var syncing by MainState(false)
    private val wearPrefs = app.getSharedPreferences("wearable_state", android.content.Context.MODE_PRIVATE) // timestamps only
    fun lastWearableSync(): Long? = wearPrefs.getLong("last", 0L).takeIf { it > 0 }

    /** Reads Health Connect. First run takes up to a year of history if allowed, then the last 14 days. */
    fun syncWearables(quiet: Boolean = false) = viewModelScope.launch(Dispatchers.IO) {
        val r = repo ?: return@launch
        if (!hc.available() || hc.granted().isEmpty()) return@launch
        syncing = true
        try {
            val first = r.db.observations().count() == 0
            val res = hc.sync(r, first)
            wearPrefs.edit().putLong("last", System.currentTimeMillis()).apply()
            if (!quiet) message = if (hebrew) "סונכרנו ${res.perMetric.values.sum()} רשומות מ־${res.days} ימים" else "Synced ${res.perMetric.values.sum()} records from ${res.days} days"
        } catch (e: Exception) { if (!quiet) message = (if (hebrew) "הסנכרון נכשל: " else "Sync failed: ") + e.message }
        finally { syncing = false; bumpVersion() }
    }

    fun saveRegimen(id: String?, e: os.health.app.data.Repo.RegimenEdit) = io { repo!!.saveRegimen(id, e); withContext(Dispatchers.Main) { back() } }
    fun stopRegimen(id: String, reason: String?) = io { repo!!.stopRegimen(id, LocalDate.now(repo!!.zone), reason); withContext(Dispatchers.Main) { back() } }
    fun deleteRegimen(id: String) = io { repo!!.deleteRegimen(id); withContext(Dispatchers.Main) { back() } }
    fun applyRegimenChange(eventId: String) = io { repo!!.applyRegimenChange(eventId) }
    fun saveNote(key: String, text: String) = io { repo!!.saveNote(key, text) }

    // ---------- advisor ----------

    val providers = os.health.app.vault.ProviderStore(app)
    fun activeProvider(): os.health.app.vault.ProviderConfig? = providers.list().let { l -> l.firstOrNull { it.enabled && it.model.isNotBlank() } }
    /** "review" or "ask" while a request is out. */
    var advisorBusy by MainState<String?>(null)
    var advisorStatus by MainState<String?>(null)

    fun saveAdvisor(cfg: os.health.app.vault.ProviderConfig, profile: os.health.core.advisor.AdvisorProfile) = io {
        providers.save(listOf(cfg.copy(enabled = true)))
        repo!!.saveAdvisorProfile(profile)
        withContext(Dispatchers.Main) { back() }
    }

    fun testProvider(cfg: os.health.app.vault.ProviderConfig, done: (List<String>?, String?) -> Unit) = viewModelScope.launch(Dispatchers.IO) {
        val res = try { os.health.app.advisor.AiClient(cfg, 30_000).listModels().sorted() to null } catch (e: Exception) { null to (e.message ?: e.javaClass.simpleName) }
        withContext(Dispatchers.Main) { done(res.first, res.second) }
    }

    fun consentAndReview() = io { repo!!.putSetting("advisor.consent", "1"); withContext(Dispatchers.Main) { back() }; runReview() }

    private fun advisorRequest(kind: String, question: String?) = viewModelScope.launch(Dispatchers.IO) {
        val r = repo ?: return@launch
        val cfg = activeProvider() ?: run { message = if (hebrew) "צריך קודם לחבר AI" else "Connect an AI first"; return@launch }
        advisorBusy = kind
        try {
            val ctx = r.advisorContext()
            val status: (String) -> Unit = { m -> advisorStatus = if (hebrew) "המודל עמוס, מנסה שוב (${m.removePrefix("models/")})…" else "Model busy, trying again (${m.removePrefix("models/")})…" }
            val client = os.health.app.advisor.AiClient(cfg)
            val id = if (kind == "review") {
                val (text, used) = client.completeResilient(os.health.core.advisor.AdvisorPrompt.review(hebrew), ctx, true, status)
                val reply = os.health.core.advisor.AdvisorReplies.parse(text)
                    ?: throw java.io.IOException(if (hebrew) "התשובה לא הגיעה במבנה הנכון. נסה שוב." else "The reply was not in the expected format. Try again.")
                r.saveAdvisorReport("REVIEW", cfg.name, used, null, os.health.core.advisor.AdvisorReplies.encode(reply), ctx.length)
            } else {
                val (text, used) = client.completeResilient(os.health.core.advisor.AdvisorPrompt.ask(hebrew), ctx + "\n\n# QUESTION\n" + question, false, status)
                r.saveAdvisorReport("ASK", cfg.name, used, question, text.trim(), ctx.length)
            }
            withContext(Dispatchers.Main) {
                if (route == Route.AdvisorAsk) stack.removeAt(stack.lastIndex)
                stack += Route.AdvisorReport(id)
            }
        } catch (e: Exception) {
            message = (if (hebrew) "היועץ לא ענה: " else "The advisor did not answer: ") + (e.message ?: e.javaClass.simpleName)
        } finally { advisorBusy = null; advisorStatus = null; bumpVersion() }
    }

    fun runReview() = advisorRequest("review", null)
    fun askAdvisor(q: String) = advisorRequest("ask", q)
    fun startExperiment(e: os.health.core.advisor.AdvisorReply.SuggestedExperiment) = io { repo!!.startExperiment(e.title, e.change, e.marker, e.weeks, hebrew) }
    fun endExperiment(id: String, statusAndNote: String) = io { repo!!.endExperiment(id, statusAndNote.substringBefore('|'), statusAndNote.substringAfter('|', "")) }
    // ---------- training ----------

    var trainingBusy by MainState<String?>(null)
    var trainingDraft by MainState<os.health.core.training.ProgramDraft?>(null)
    var trainingDraftText: String? = null
    var trainingPhoto by MainState<Pair<ByteArray, String>?>(null)

    private fun readImageOrPdf(uri: Uri): Pair<ByteArray, String> {
        val cr = getApplication<Application>().contentResolver
        val mime = cr.getType(uri) ?: "image/jpeg"
        val bytes = cr.openInputStream(uri)!!.use { it.readBytes() }
        if (mime == "application/pdf" || !mime.startsWith("image/")) return bytes to mime
        // Large phone photos are scaled to about 2000 px: enough to read, much faster to send.
        val o = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
        android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o)
        var sample = 1; while (maxOf(o.outWidth, o.outHeight) / (sample * 2) >= 2000) sample *= 2
        val bmp = android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, android.graphics.BitmapFactory.Options().apply { inSampleSize = sample }) ?: return bytes to mime
        val out = java.io.ByteArrayOutputStream(); bmp.compress(android.graphics.Bitmap.CompressFormat.JPEG, 88, out)
        return out.toByteArray() to "image/jpeg"
    }

    fun extractProgramFile(uri: Uri) = viewModelScope.launch(Dispatchers.IO) {
        val cfg = activeProvider() ?: return@launch
        trainingBusy = "extract"
        try {
            val (bytes, mime) = readImageOrPdf(uri)
            val (text, _) = os.health.app.advisor.AiClient(cfg).completeFileResilient(os.health.core.training.TrainingPrompt.extract(),
                "Transcribe this training program.", bytes, mime)
            val d = os.health.core.training.TrainingJson.draft(text)?.takeIf { !it.isEmpty }
                ?: throw java.io.IOException(if (hebrew) "לא הצלחתי לקרוא תוכנית מהקובץ" else "Could not read a program from the file")
            trainingDraftText = null; trainingDraft = d
            withContext(Dispatchers.Main) { stack += Route.TrainingEdit }
        } catch (e: Exception) { message = (if (hebrew) "קריאת התוכנית נכשלה: " else "Reading failed: ") + (e.message ?: e.javaClass.simpleName) }
        finally { trainingBusy = null }
    }

    fun extractProgramText(text: String) = viewModelScope.launch(Dispatchers.IO) {
        trainingBusy = "extract"
        try {
            val cfg = activeProvider()
            val ai = cfg?.let { c -> try {
                os.health.core.training.TrainingJson.draft(os.health.app.advisor.AiClient(c).completeResilient(os.health.core.training.TrainingPrompt.extract(), text, true).first)
            } catch (e: Exception) { null } }
            val d = ai?.takeIf { !it.isEmpty } ?: os.health.core.training.ProgramText.parse(text)
            if (d.isEmpty) { message = if (hebrew) "לא נמצאו תרגילים בטקסט" else "No exercises found in the text"; return@launch }
            trainingDraftText = text; trainingDraft = d
            withContext(Dispatchers.Main) { stack += Route.TrainingEdit }
        } finally { trainingBusy = null }
    }

    fun saveProgram(d: os.health.core.training.ProgramDraft, start: java.time.LocalDate) = io {
        val pid = repo!!.training.saveProgram(d, start, trainingDraftText)
        trainingDraft = null; trainingDraftText = null
        withContext(Dispatchers.Main) {
            while (stack.size > 1 && (route == Route.TrainingEdit || route == Route.TrainingUpload)) stack.removeAt(stack.lastIndex)
            if (route != Route.Training) stack += Route.Training
        }
        if (activeProvider() != null) analyzeProgram(pid)
    }

    fun analyzeProgram(pid: String) = viewModelScope.launch(Dispatchers.IO) {
        val r = repo ?: return@launch; val cfg = activeProvider() ?: return@launch
        trainingBusy = "analyze"; bumpVersion()
        try {
            val (text, used) = os.health.app.advisor.AiClient(cfg).completeResilient(os.health.core.training.TrainingPrompt.analysis(hebrew), r.training.analysisContext(pid), true)
            val a = os.health.core.training.TrainingJson.analysis(text) ?: throw java.io.IOException(if (hebrew) "התשובה לא הגיעה במבנה הנכון" else "Unexpected reply format")
            r.training.saveAnalysis(pid, os.health.core.training.TrainingJson.json.encodeToString(os.health.core.training.ProgramAnalysis.serializer(), a), used)
        } catch (e: Exception) { message = (if (hebrew) "ניתוח התוכנית נכשל: " else "Analysis failed: ") + (e.message ?: e.javaClass.simpleName) }
        finally { trainingBusy = null; bumpVersion() }
    }

    fun endReview(pid: String) = viewModelScope.launch(Dispatchers.IO) {
        val r = repo ?: return@launch; val cfg = activeProvider() ?: return@launch
        trainingBusy = "review"; bumpVersion()
        try {
            val sleep = r.training.sleepFacts(pid)?.let { s -> "\nSleep/recovery from the watch, program vs 90 days before (nights with data ${s.nights} vs ${s.beforeNights}): " +
                "sleep h ${s.sleepH} vs ${s.beforeSleepH}, HRV ${s.hrv} vs ${s.beforeHrv}, resting HR ${s.rhr} vs ${s.beforeRhr}" } ?: "\nNot enough watch data for sleep observations."
            val (text, _) = os.health.app.advisor.AiClient(cfg).completeResilient(os.health.core.training.TrainingPrompt.endReview(hebrew),
                r.training.endFacts(pid) + sleep + "\n\n" + r.training.analysisContext(pid), true)
            val rv = os.health.core.training.TrainingJson.endReview(text) ?: throw java.io.IOException(if (hebrew) "התשובה לא הגיעה במבנה הנכון" else "Unexpected reply format")
            r.training.saveReview(pid, os.health.core.training.TrainingJson.json.encodeToString(os.health.core.training.EndReview.serializer(), rv))
        } catch (e: Exception) { message = (if (hebrew) "הסיכום נכשל: " else "Summary failed: ") + (e.message ?: e.javaClass.simpleName) }
        finally { trainingBusy = null; bumpVersion() }
    }

    fun setTrainingDay(d: String) = io { repo!!.putSetting("training.day", d) }
    fun updateTrainingWeight(id: String, kg: String?) = io { repo!!.training.updateWeight(id, kg) }
    fun logTrainingPain(pid: String, ex: String, sev: String, loc: String?, note: String?) = io { repo!!.training.logPain(pid, ex, sev, loc, note) }
    fun pickTrainingPhoto(uri: Uri) = viewModelScope.launch(Dispatchers.IO) { try { trainingPhoto = readImageOrPdf(uri) } catch (e: Exception) { message = e.message } }

    fun saveCheckpoint(c: os.health.app.data.TrainingCheckpointEntity, ms: List<os.health.app.data.TrainingMeasureEntity>) = io {
        val r = repo!!
        val photo = trainingPhoto
        val withPhoto = if (photo != null) c.copy(photoSourceId = r.training.savePhoto(photo.first, photo.second, c.photoSourceId)) else c
        r.training.saveCheckpoint(withPhoto, ms)
        trainingPhoto = null
        withContext(Dispatchers.Main) { back() }
    }

    fun deleteAdvisorReport(id: String) = io { repo!!.deleteAdvisorReport(id); withContext(Dispatchers.Main) { back() } }
    fun dismissRegimenChange(eventId: String) = io { repo!!.dismissRegimenChange(eventId) }
    var modelProgress by MainState<Float?>(null)
    private val stats = app.getSharedPreferences("speech_stats", android.content.Context.MODE_PRIVATE) // numbers only

    /** Last transcription times in ms (no content), for the device check in Settings. */
    fun latencies(): List<Long> = stats.getString("ms", "").orEmpty().split(',').mapNotNull { it.toLongOrNull() }

    fun downloadModel(m: SpeechModel) = viewModelScope.launch(Dispatchers.IO) {
        modelProgress = 0f
        try { SpeechModels.download(getApplication(), m) { modelProgress = it }
            message = if (hebrew) "מודל הדיבור הותקן ואומת" else "Speech model installed and verified"
        } catch (e: Exception) { message = (if (hebrew) "ההורדה נכשלה: " else "Download failed: ") + e.message }
        finally { modelProgress = null; bumpVersion() }
    }

    fun deleteModel() { whisper.release(); SpeechModels.delete(getApplication()); bumpVersion() }

    /** Whisper path: audio exists only in memory and is cleared after transcription. */
    fun transcribeAndSave(audio: FloatArray, onDone: (Boolean) -> Unit) = viewModelScope.launch {
        try {
            val (text, ms) = whisper.transcribe(audio)
            stats.edit().putString("ms", (latencies() + ms).takeLast(20).joinToString(",")).apply()
            if (text.isBlank() || text == "[BLANK_AUDIO]") { onDone(false); return@launch }
            saveLog(text, whisper.name)
            onDone(true)
        } catch (e: Exception) { message = e.message; onDone(false) }
    }

    /** Technical details of the previous crash, shown once so they can be copied and sent. */
    var lastCrash by MainState<String?>(null)
        internal set

    init {
        lastCrash = os.health.app.CrashLog.takeLast(app)
        // Two small file checks, done synchronously so the first frame already shows the right screen.
        state = try {
            if (Vault.exists(app)) {
                Vault.readMeta(app)?.let { hebrew = it.language == "he" }
                VaultState.Locked
            } else VaultState.None
        } catch (e: Exception) { VaultState.Failed("Could not read the vault") }
    }

    fun go(r: Route) { if (r in listOf(Route.Home, Route.Health, Route.Timeline, Route.Ask)) { stack.clear() }; stack += r }
    fun back(): Boolean { if (stack.size <= 1) return false; stack.removeAt(stack.lastIndex); return true }
    fun bump() { bumpVersion() }
    private fun bumpVersion() { main.post { version = version + 1 } }
    private val main = android.os.Handler(android.os.Looper.getMainLooper())

    private fun io(block: suspend () -> Unit) = viewModelScope.launch(Dispatchers.IO) {
        busy = true
        try { block() } catch (e: Throwable) { message = e.message ?: e.javaClass.simpleName } finally { busy = false; bumpVersion() }
    }

    // ---------- vault ----------

    fun createVault(language: String) = io {
        val (v, code) = Vault.create(getApplication(), language)
        vault = v; hebrew = language == "he"
        state = VaultState.NewCode(code)
    }

    fun confirmRecoveryTest(code: String, typed: String): Boolean {
        val ok = os.health.core.crypto.VaultCrypto.normalizeRecoveryCode(typed) == os.health.core.crypto.VaultCrypto.normalizeRecoveryCode(code)
        if (ok) {
            vault!!.updateMeta { it.copy(recoveryVerified = true) }
            state = VaultState.Ready(Repo(vault!!))
        }
        return ok
    }

    fun unlocked() = io {
        val v = vault ?: Vault.open(getApplication()).also { vault = it }
        hebrew = v.meta.language == "he"
        val repo = Repo(v)
        Reminders.reconcile(getApplication(), repo)
        state = VaultState.Ready(repo)
        syncWearables(quiet = true)
    }

    fun lock() { if (state is VaultState.Ready) state = VaultState.Locked }

    fun setLanguage(he: Boolean) = io { vault?.updateMeta { it.copy(language = if (he) "he" else "en") }; hebrew = he }

    fun restore(uri: Uri, code: String) = io {
        val v = Archive.restore(getApplication(), uri, code)
        vault = v; hebrew = v.meta.language == "he"
        val repo = Repo(v)
        Reminders.reconcile(getApplication(), repo)
        state = VaultState.Ready(repo)
        message = if (hebrew) "השחזור הושלם ואומת" else "Restore complete and verified"
    }

    fun backup(uri: Uri) = io {
        val n = Archive.export(getApplication(), vault!!, uri)
        message = if (hebrew) "גיבוי מוצפן נשמר ($n פריטים)" else "Encrypted backup saved ($n items)"
    }

    // ---------- labs ----------

    fun importFile(uri: Uri) = io {
        val r = repo ?: return@io
        val cr = getApplication<Application>().contentResolver
        val name = uri.lastPathSegment.orEmpty().lowercase()
        val importer = LabImporter(r.vault)
        val result = cr.openInputStream(uri)!!.use { input ->
            val all = input.readBytes()
            val head = all.copyOf(minOf(4, all.size))
            if (head.size == 4 && head[0] == 'P'.code.toByte() && head[1] == 'K'.code.toByte()) importer.stageZip(all.inputStream())
            else if (name.endsWith(".json") || all.firstOrNull() == '{'.code.toByte()) importer.stageJson(all.decodeToString())
            else StageResult.Rejected(listOf(if (hebrew) "כרגע אפשר לייבא קובץ ZIP או JSON בפורמט HealthOS_Import" else "For now, import a HealthOS_Import ZIP or JSON file"))
        }
        when (result) {
            is StageResult.Staged -> withContext(Dispatchers.Main) { go(Route.ImportPreview(result.batchId)) }
            is StageResult.Rejected -> message = result.errors.take(5).joinToString("\n")
        }
    }

    fun commitBatch(batchId: String) = io {
        val r = repo ?: return@io
        LabImporter(r.vault).commit(batchId)
        // A verified report can complete matching reminders, only test by test.
        val analytes = r.db.labs().resultsOfBatch(batchId).filter { it.reviewState == "VERIFIED" }.mapNotNull { it.analyteCode }.toSet()
        os.health.core.care.CareSchedule.completedBy(r.db.care().all().map(r::toCore), analytes).forEach { r.complete(it.id) }
        withContext(Dispatchers.Main) { stack.clear(); stack += Route.Home; stack += Route.Labs }
    }

    fun discardBatch(batchId: String) = io {
        LabImporter(repo!!.vault).rollback(batchId)
        withContext(Dispatchers.Main) { back() }
    }

    fun resolve(rowId: String, d: RowDecision) = io {
        repo!!.resolve(rowId, d)
        withContext(Dispatchers.Main) { back() }
    }

    // ---------- logs ----------

    fun parse(text: String): ParseResult = EnglishParser.parse(text, ZonedDateTime.now(ZoneId.of(repo?.vault?.meta?.zone ?: "Europe/Lisbon")))

    fun saveLog(text: String, recognizer: String) = io {
        val r = repo ?: return@io
        val now = ZonedDateTime.now(r.zone)
        // Never lose what was said: if reading it fails, the words are kept as a note for review.
        val p = try { EnglishParser.parse(text, now) } catch (e: Throwable) {
            os.health.core.voice.ParseResult(listOf(os.health.core.voice.ParsedEvent(os.health.core.voice.EventKind.NOTE,
                os.health.core.voice.Assertion.OCCURRED, os.health.core.voice.EventTime(now, os.health.core.voice.TimePrecision.MINUTE),
                mapOf("_text" to text), text.indices, true)), null, false, "fallback")
        }
        val saved = r.saveCapture(text, p, now, recognizer, "en")
        saved.careItemId?.let { Reminders.schedule(getApplication(), r, it) }
        lastSaved = saved to p
    }

    fun undoLast() = io {
        val (s, _) = lastSaved ?: return@io
        repo!!.undoCapture(s)
        s.careItemId?.let { Reminders.cancel(getApplication(), it) }
        lastSaved = null
    }

    fun confirmEvent(id: String, update: Map<String, String>, shiftDays: Long = 0) = io { repo!!.confirmEvent(id, update, shiftDays) }
    fun deleteLog(sourceId: String) = io { repo!!.deleteEventsOfSource(sourceId); withContext(Dispatchers.Main) { back() } }

    fun addCare(title: String, due: LocalDate?) = io {
        val r = repo!!
        val id = r.addCareItem(title, due, CareOrigin.USER_SCHEDULE)
        Reminders.schedule(getApplication(), r, id)
    }

    fun snooze(id: String) = io { repo!!.snooze(id, LocalDate.now(repo!!.zone).plusDays(7)); Reminders.schedule(getApplication(), repo!!, id) }
    fun complete(id: String) = io { repo!!.complete(id); Reminders.cancel(getApplication(), id) }
}
