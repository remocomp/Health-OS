package os.health.app.ui

import android.Manifest
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color as AColor
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import os.health.app.data.Repo
import os.health.app.importer.LabImporter
import os.health.app.vault.ProviderStore
import os.health.app.voice.Speech
import os.health.core.care.CareSchedule
import os.health.core.care.CareStatus
import java.io.File
import java.time.LocalDate
import java.util.UUID

@Composable
fun AppRoot(m: AppModel, requestUnlock: () -> Unit) {
    HealthTheme(m.hebrew) {
        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
            val bars = if (m.state is VaultState.Ready) Modifier else Modifier.systemBarsPadding()
            Box(bars.fillMaxSize()) { when (val s = m.state) {
                VaultState.Loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                VaultState.None -> Onboarding(m)
                is VaultState.NewCode -> RecoveryCodeScreen(s.code) { m.confirmRecoveryTest(s.code, it) }
                VaultState.Locked -> LockedScreen(requestUnlock)
                is VaultState.Failed -> Text(s.message, Modifier.padding(24.dp))
                is VaultState.Ready -> Main(m, s.repo)
            } }
            m.lastCrash?.let { crash ->
                val clip = androidx.compose.ui.platform.LocalClipboardManager.current
                AlertDialog(onDismissRequest = { m.lastCrash = null },
                    title = { Text(tr("The app closed unexpectedly last time", "האפליקציה נסגרה בפעם הקודמת")) },
                    text = { Text(tr("Copy the technical details and paste them to Claude so it can be fixed. They contain no health data.",
                        "אפשר להעתיק את הפרטים הטכניים ולהדביק ל־Claude כדי שזה יתוקן. אין בהם מידע רפואי.")) },
                    confirmButton = { TextButton({ clip.setText(androidx.compose.ui.text.AnnotatedString(crash)); m.lastCrash = null }) { Text(tr("Copy details", "העתקת הפרטים")) } },
                    dismissButton = { TextButton({ m.lastCrash = null }) { Text(tr("Close", "סגירה")) } })
            }
            m.message?.let { msg ->
                AlertDialog(onDismissRequest = { m.message = null }, confirmButton = { TextButton({ m.message = null }) { Text(tr("OK", "הבנתי")) } },
                    text = { Text(msg) })
            }
        }
    }
}

private val Int.dp get() = androidx.compose.ui.unit.Dp(this.toFloat())

@Composable
private fun Onboarding(m: AppModel) {
    var restoring by remember { mutableStateOf(false) }
    var code by remember { mutableStateOf("") }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) m.restore(uri, code) }
    if (!restoring) WelcomeScreen(onCreate = m::createVault, onRestore = { restoring = true })
    else RestoreScreen(onPick = { code = it; pick.launch(arrayOf("*/*")) }, onBack = { restoring = false })
}

@Composable
private fun Main(m: AppModel, repo: Repo) {
    val ctx = LocalContext.current
    val he = m.hebrew
    var voice by remember { mutableStateOf<VoiceUi?>(null) }
    var clarifyIndex by remember { mutableStateOf(-1) }

    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) m.importFile(uri) }
    val backupLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri -> if (uri != null) m.backup(uri) }
    val notifyPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    val hcPermission = rememberLauncherForActivityResult(androidx.health.connect.client.PermissionController.createRequestPermissionResultContract()) { granted ->
        if (granted.isNotEmpty()) m.syncWearables() else m.bump()
    }
    fun askNotifications() { if (Build.VERSION.SDK_INT >= 33) notifyPermission.launch(Manifest.permission.POST_NOTIFICATIONS) }

    val scope = rememberCoroutineScope()
    var ticker by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }

    fun startListening() {
        if (m.whisper.available()) {
            if (!m.recorder.start()) { voice = VoiceUi.Failed(if (he) "לא ניתן להפעיל את המיקרופון." else "Could not start the microphone."); return }
            voice = VoiceUi.Recording(0)
            ticker = scope.launch {
                while (true) {
                    kotlinx.coroutines.delay(500)
                    val s = m.recorder.seconds().toInt()
                    if (voice is VoiceUi.Recording) voice = VoiceUi.Recording(s)
                    if (s >= m.recorder.maxSeconds) break
                }
            }
            return
        }
        if (!m.speech.available()) {
            voice = VoiceUi.Failed(if (he) "זיהוי דיבור על המכשיר לא זמין בטלפון הזה. אפשר להקליד." else "On-device speech recognition is not available on this phone. You can type.")
            return
        }
        voice = VoiceUi.Listening("")
        m.speech.start { e ->
            when (e) {
                is Speech.Event.Partial -> voice = VoiceUi.Listening(e.text)
                is Speech.Event.Final -> {
                    m.speech.stopAndRelease()
                    if (e.text.isBlank()) voice = VoiceUi.Failed(if (he) "לא נקלט דיבור." else "No speech was captured.")
                    else { voice = null; m.saveLog(e.text, m.speech.engineName); clarifyIndex = 0 }
                }
                Speech.Event.ModelMissing -> {
                    m.speech.requestModelDownload()
                    voice = VoiceUi.Failed(if (he) "זיהוי הדיבור של הטלפון לא מוכן באנגלית. הכי פשוט: הגדרות ← מנוע דיבור ← הורדת Whisper. בינתיים אפשר להקליד."
                        else "The phone's speech recognition isn't ready for English. Easiest fix: Settings → Speech engine → download Whisper. You can type meanwhile.")
                }
                is Speech.Event.Error -> voice = VoiceUi.Failed(if (he) "הזיהוי נכשל (${e.code}). אפשר להוריד את Whisper בהגדרות ← מנוע דיבור, או להקליד."
                    else "Recognition failed (${e.code}). You can download Whisper in Settings → Speech engine, or type.")
            }
        }
    }
    val micPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) startListening() else voice = VoiceUi.Failed(if (he) "אין הרשאת מיקרופון. אפשר להקליד." else "No microphone permission. You can type.")
    }
    fun onMic() = micPermission.launch(Manifest.permission.RECORD_AUDIO)

    BackHandler(enabled = m.stack.size > 1 || voice != null) { if (voice != null) { m.speech.cancel(); voice = null } else m.back() }

    val topLevel = m.route in listOf(Route.Home, Route.Health, Route.Timeline, Route.Ask)
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        bottomBar = {
            Column {
                voice?.let { v ->
                    VoicePanel(v,
                        onStop = {
                            if (v is VoiceUi.Recording) {
                                ticker?.cancel()
                                val audio = m.recorder.stop()
                                if (audio.size < 16000 / 2) voice = VoiceUi.Failed(if (he) "ההקלטה קצרה מדי." else "The recording was too short.")
                                else {
                                    voice = VoiceUi.Processing
                                    m.transcribeAndSave(audio) { ok ->
                                        voice = if (ok) null else VoiceUi.Failed(if (he) "לא זוהה דיבור. אפשר לנסות שוב או להקליד." else "No speech recognized. Retry or type.")
                                        if (ok) clarifyIndex = 0
                                    }
                                }
                            } else m.speech.stop()
                        },
                        onCancel = { ticker?.cancel(); if (v is VoiceUi.Recording) m.recorder.cancel() else m.speech.cancel(); voice = null },
                        onRetry = { startListening() },
                        onType = { ticker?.cancel(); if (v is VoiceUi.Recording) m.recorder.cancel() else m.speech.cancel(); voice = VoiceUi.Typing(it) },
                        onSaveTyped = { voice = null; m.saveLog(it, "typed"); clarifyIndex = 0 })
                }
                m.lastSaved?.let { (saved, parse) ->
                    val pending = parse.events.withIndex().filter { it.value.confirm != null }
                    if (clarifyIndex >= 0 && (parse.mentionsOtherPerson || pending.isNotEmpty())) {
                        val first = pending.firstOrNull()
                        Clarification(first?.value ?: parse.events.firstOrNull() ?: return@let, parse.mentionsOtherPerson && first == null,
                            onAnswer = { upd, shift -> first?.let { m.confirmEvent(saved.eventIds[it.index], upd, shift) }; clarifyIndex = -1 },
                            onLater = { clarifyIndex = -1 })
                    }
                    if (saved.labels.isNotEmpty()) SavedBar(saved.labels, he, onUndo = { m.undoLast(); clarifyIndex = -1 }, onDismiss = { m.lastSaved = null })
                    if (saved.careItemId != null) androidx.compose.runtime.LaunchedEffect(saved.careItemId) { askNotifications() }
                }
                if (topLevel && voice == null) NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                    listOf(Triple(Route.Home, Icons.Filled.Home, tr("Home", "בית")), Triple(Route.Health, Icons.Filled.FavoriteBorder, tr("Health", "בריאות")),
                        Triple(Route.Timeline, Icons.AutoMirrored.Filled.List, tr("Timeline", "ציר זמן")), Triple(Route.Ask, Icons.Filled.Search, tr("Ask", "שאלה")))
                        .forEach { (r, icon, label) ->
                            NavigationBarItem(selected = m.route == r, onClick = { m.go(r) }, icon = { Icon(icon, null) }, label = { Text(label) })
                        }
                }
            }
        },
    ) { pad ->
        Box(Modifier.padding(pad).fillMaxSize()) {
            Screen(m, repo, m.route, onMic = { onMic() }, onWrite = { voice = VoiceUi.Typing("") },
                onUpload = { importLauncher.launch(arrayOf("application/zip", "application/json", "application/octet-stream", "*/*")) },
                onBackup = { backupLauncher.launch("HealthOS-backup-${LocalDate.now()}.hosbak") },
                onConnectHealth = { hcPermission.launch(m.hc.readPermissions + m.hc.historyPermission) },
                onAddCare = { t, d -> m.addCare(t, d); askNotifications() },
                share = { text ->
                    ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), null))
                })
            if (m.busy) CircularProgressIndicator(Modifier.align(Alignment.Center))
        }
    }
}

@Composable
private fun Screen(
    m: AppModel, repo: Repo, route: Route, onMic: () -> Unit, onWrite: () -> Unit, onUpload: () -> Unit, onBackup: () -> Unit,
    onConnectHealth: () -> Unit,
    onAddCare: (String, LocalDate?) -> Unit, share: (String) -> Unit,
) {
    val he = m.hebrew
    val v = m.version
    @Composable fun <T> load(key: Any?, initial: T, f: () -> T): T =
        produceState(initial, v, key) { value = withContext(Dispatchers.IO) { f() } }.value

    when (route) {
        Route.Home -> {
            val data = load(route, emptyList<HomeCard>() to 0) { homeCards(repo, he) }
            HomeScreen(if (he) "החשבון שלי" else "My account", HomeRules.order(data.first), data.second, onMic, onUpload, onWrite,
                onShortcut = { m.go(Route.Home); m.stack += it },
                onCard = { c -> when (val t = c.target) { is Route -> m.stack += t; is String -> m.complete(t) } },
                onSnooze = { c -> (c.target as? String)?.let(m::snooze) },
                onSeeAll = { m.stack += Route.ReviewList }, onLock = m::lock, onSettings = { m.stack += Route.Settings })
        }
        Route.Health -> {
            val sections = load(route, emptyList<HubSection>()) {
                val out = mutableListOf<HubSection>()
                val labs = repo.verifiedPoints().size
                if (labs > 0) out += HubSection(if (he) "בדיקות" else "Labs", labs, Route.Labs)
                val care = repo.db.care().all().size
                if (care > 0) out += HubSection(if (he) "מעקב מונע" else "Prevention", care, Route.Prevention)
                val regs = repo.activeRegimens().size + repo.stoppedRegimens().size
                if (regs > 0) out += HubSection(if (he) "תוספים ותרופות" else "Supplements & medications", regs, Route.Supplements)
                val obs = repo.db.observations().count()
                if (obs > 0) out += HubSection(if (he) "שינה וכושר" else "Sleep & fitness", obs, Route.SleepFitness)
                val programs = repo.training.programs().size
                out += HubSection(if (he) "אימונים" else "Training", programs, Route.Training)
                val logs = repo.db.events().allEvents().count { !it.deleted }
                if (logs > 0) out += HubSection(if (he) "רישומים (תסמינים, שינה, הרגלים)" else "Logs (symptoms, sleep, habits)", logs, Route.Timeline)
                out
            }
            HealthHub(sections, { m.stack += it }, onUpload, onWrite,
                extras = listOf((if (he) "תוספים ותרופות" else "Supplements & medications") to Route.Supplements,
                    (if (he) "שינה וכושר מ־Google Health" else "Sleep & fitness from Google Health") to Route.SleepFitness))
        }
        Route.Labs -> {
            val data = load(route, Pair(null as os.health.core.insights.InsightReport?, 0)) { repo.insights() to repo.reviewQueue().size }
            LabsOverview(data.first, he, data.second, { m.stack += Route.Series(it) }, { m.stack += Route.ReviewList }, onUpload,
                { m.stack += Route.VisitSummary }, { m.back() })
        }
        is Route.Series -> {
            val mi = load(route, null as os.health.core.insights.MarkerInsight?) { repo.insights().byKey(route.key) }
            val a = mi?.analysis
            if (a != null) SeriesDetail(a, he, insight = mi, onSaveNote = { k, t -> m.saveNote(k, t) }, onPoint = { p ->
                val r = repo.db.labs().result(p.source.id)
                val rep = r?.let { repo.db.labs().report(it.reportId) }
                if (rep?.sourceId != null) m.stack += Route.Source(rep.sourceId, r.page, r.rawRow)
                else m.message = if (he) "הקובץ המקורי ממתין: ${r?.rawRow}" else "Original file pending: ${r?.rawRow}"
            }, onBack = { m.back() })
        }
        Route.ReviewList -> {
            val items = load(route, emptyList<ReviewItem>()) { reviewItems(repo) }
            ReviewList(items, he, { m.stack += Route.Review(it) }, { m.back() })
        }
        is Route.Review -> {
            val data = load(route, null as Pair<ReviewItem, Bitmap?>?) {
                val r = repo.db.labs().result(route.rowId) ?: return@load null
                val rep = repo.db.labs().report(r.reportId)
                ReviewItem(r, rep) to rep?.sourceId?.let { renderPage(m, repo, it, r.page) }
            }
            if (data != null) ReviewRowScreen(data.first, data.second, he, { m.resolve(route.rowId, it) }, { m.back() })
        }
        is Route.Source -> {
            val data = load(route, null as Pair<Bitmap?, String?>?) {
                val t = repo.db.events().transcript(route.sourceId)
                (if (t == null) renderPage(m, repo, route.sourceId, route.page) else null) to t?.original
            }
            Column {
                SourceViewer(data?.first, route.page, route.quote, data?.second) { m.back() }
            }
            if (data?.second != null) TextButton(onClick = { m.deleteLog(route.sourceId) }, modifier = Modifier.padding(16.dp)) {
                Text(tr("Delete the entries from this log", "מחיקת הרשומות מהרישום הזה"))
            }
        }
        is Route.ImportPreview -> {
            val s = load(route, null as os.health.app.importer.BatchSummary?) { LabImporter(repo.vault).summary(route.batchId) }
            if (s != null) ImportPreview(s, he, { m.commitBatch(route.batchId) }, { m.discardBatch(route.batchId) }, { m.back() })
        }
        Route.Prevention -> {
            val items = load(route, emptyList<CareRow>()) {
                val today = LocalDate.now(repo.zone)
                repo.db.care().all().map { c -> val core = repo.toCore(c); CareRow(c.id, c.title, core.due, CareSchedule.status(core, today)) }
                    .sortedWith(compareBy({ it.status == CareStatus.DONE }, { it.due ?: LocalDate.MAX }))
            }
            PreventionScreen(items, he, onAddCare, { m.complete(it) }, { m.back() })
        }
        Route.Timeline -> {
            val entries = load(route, emptyList<os.health.app.data.TimelineEntry>()) { repo.timeline() }
            TimelineScreen(entries, he) { e ->
                if (e.kind == "LAB_REPORT") m.stack += Route.Labs
                else if (e.kind == "TRAINING_PROGRAM") m.stack += Route.Training
                else if (e.kind == "TRAINING_REVIEW") m.stack += Route.TrainingReview(e.id.removePrefix("programreview:"))
                else if (e.sourceId != null) m.stack += Route.Source(e.sourceId, 1, null)
            }
        }
        Route.Ask -> {
            val analyses = load(route, emptyList<os.health.core.labs.SeriesAnalysis>()) { repo.analyses() }
            AskScreen(he, search = { repo.search(it) }, analyses,
                onOpenHit = { h -> if (h.sourceId != null) m.stack += Route.Source(h.sourceId, h.resultId?.let { repo.db.labs().result(it)?.page } ?: 1, if (h.resultId != null) h.detail else null) },
                onSeries = { m.stack += Route.Series(it) }, onVisit = { m.stack += Route.VisitSummary }, onPrevention = { m.stack += Route.Prevention })
        }
        Route.VisitSummary -> {
            val text = load(route, null as String?) { buildVisitSummary(repo, he) }
            if (text != null) VisitSummaryScreen(text, share) { m.back() }
        }
        Route.Supplements -> {
            val data = load(route, Triple(emptyList<os.health.app.data.RegimenEntity>(), emptyList<os.health.app.data.RegimenEntity>(),
                emptyList<Pair<os.health.app.data.EventEntity, Map<String, String>>>())) {
                Triple(repo.activeRegimens(), repo.stoppedRegimens(), repo.pendingRegimenChanges().map { it to repo.payload(it) })
            }
            SupplementsScreen(data.first, data.second, data.third, he, onEdit = { m.stack += Route.RegimenEdit(it?.id) },
                onApply = m::applyRegimenChange, onDismiss = m::dismissRegimenChange, onSpeak = onMic, onBack = { m.back() })
        }
        is Route.RegimenEdit -> {
            val existing = load(route, null as os.health.app.data.RegimenEntity?) { route.id?.let { repo.db.regimens().get(it) } }
            if (route.id == null || existing != null) androidx.compose.runtime.key(existing?.id) {
                RegimenEditor(existing, he, onSave = { m.saveRegimen(route.id, it) }, onStop = { r -> m.stopRegimen(route.id!!, r) },
                    onDelete = { m.deleteRegimen(route.id!!) }, onBack = { m.back() })
            }
        }
        Route.SleepFitness -> {
            val data = load(route to m.syncing, null as WearableData?) {
                val granted = kotlinx.coroutines.runBlocking { runCatching { m.hc.granted() }.getOrDefault(emptySet()) }
                val obs = repo.db.observations().since(System.currentTimeMillis() - 31L * 86_400_000)
                val rows = os.health.app.wearable.WearableSummary.daily(obs, LocalDate.now(), 30)
                WearableData(m.hc.sdkStatus(), granted.isNotEmpty(), granted, rows, os.health.app.wearable.WearableSummary.coverage(rows),
                    os.health.app.wearable.WearableSummary.origins(obs), m.lastWearableSync())
            }
            if (data != null) SleepFitnessScreen(data, he, m.syncing, onConnect = onConnectHealth, onSync = { m.syncWearables() }, onBack = { m.back() })
        }
        Route.Advisor -> {
            val data = load(route, null as AdvisorHomeData?) {
                AdvisorHomeData(m.activeProvider(), repo.setting("advisor.consent") == "1", repo.advisorReports(), repo.experiments())
            }
            AdvisorHome(data, he, m.advisorBusy, status = m.advisorStatus, onReview = { m.runReview() }, onAsk = { m.stack += Route.AdvisorAsk },
                onSetup = { m.stack += Route.AdvisorSetup }, onPreview = { m.stack += Route.AdvisorPreview },
                onOpen = { m.stack += Route.AdvisorReport(it) }, onEndExperiment = { id, s -> m.endExperiment(id, s) }, onBack = { m.back() })
        }
        Route.AdvisorSetup -> {
            val prof = load(route, null as os.health.core.advisor.AdvisorProfile?) { repo.advisorProfile() }
            if (prof != null) AdvisorSetupScreen(m.activeProvider() ?: m.providers.list().firstOrNull(), prof, he, onTest = { c, done -> m.testProvider(c, done) },
                onSave = { c, p -> m.saveAdvisor(c, p) }, onBack = { m.back() })
        }
        Route.AdvisorPreview -> {
            val ctx = load(route, null as String?) { repo.advisorContext() }
            AdvisorPreviewScreen(ctx, he, onConfirm = { m.consentAndReview() }, onBack = { m.back() })
        }
        Route.AdvisorAsk -> {
            val consented = load(route, false) { repo.setting("advisor.consent") == "1" }
            AdvisorAskScreen(he, m.advisorBusy != null, consented, onSend = { m.askAdvisor(it) }, onPreview = { m.stack += Route.AdvisorPreview }, onBack = { m.back() })
        }
        is Route.AdvisorReport -> {
            val data = load(route, null as Pair<os.health.app.data.AdvisorReportEntity?, Set<String>>?) {
                repo.advisorReport(route.id) to repo.experiments().map { it.e.title }.toSet()
            }
            val r = data?.first
            if (r != null) AdvisorReportScreen(r, he, data.second, onStart = { m.startExperiment(it) }, onDelete = { m.deleteAdvisorReport(r.id) }, onBack = { m.back() })
        }
        Route.Training -> {
            val data = load(route, null as Triple<os.health.app.data.TrainingRepo.ProgramView?, String, Pair<ByteArray?, ByteArray?>>?) {
                val v = repo.training.active()?.let { repo.training.view(it.id) }
                Triple(v, repo.setting("training.day") ?: "A", repo.training.photo(v?.start?.photoSourceId) to repo.training.photo(v?.end?.photoSourceId))
            }
            val timer by os.health.app.training.RestTimer.endsAt.collectAsState()
            val ctx = androidx.compose.ui.platform.LocalContext.current
            val notif = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
            val notifyIfNeeded = {
                if (Build.VERSION.SDK_INT >= 33 && androidx.core.content.ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED)
                    notif.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
            var day by remember(data?.second) { mutableStateOf(data?.second ?: "A") }
            if (data != null) TrainingHome(data.first, he, day, timer, m.trainingBusy, m.activeProvider() != null, data.third.first, data.third.second,
                onDay = { day = it; m.setTrainingDay(it) },
                onTimerStart = { notifyIfNeeded(); os.health.app.training.RestTimer.start(ctx) }, onTimerCancel = { os.health.app.training.RestTimer.cancel(ctx) },
                onWeight = { id, w -> m.updateTrainingWeight(id, w) },
                onPain = { ex, s, l, n -> data.first?.let { v -> m.logTrainingPain(v.program.id, ex, s, l, n) } },
                onCheckpoint = { k -> data.first?.let { v -> m.trainingPhoto = null; m.stack += Route.TrainingCheckpoint(v.program.id, k) } },
                onAnalyze = { data.first?.let { v -> m.analyzeProgram(v.program.id) } },
                onReview = { data.first?.let { v -> m.stack += Route.TrainingReview(v.program.id) } },
                onReplace = { m.stack += Route.TrainingUpload }, onBack = { m.back() })
        }
        Route.TrainingUpload -> {
            val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) m.extractProgramFile(uri) }
            TrainingUploadScreen(he, m.trainingBusy == "extract", m.activeProvider() != null, onPickFile = { picker.launch(arrayOf("image/*", "application/pdf")) },
                onText = { m.extractProgramText(it) }, onBack = { m.back() })
        }
        Route.TrainingEdit -> {
            val d = m.trainingDraft
            if (d != null) TrainingEditScreen(d, he, onSave = { draft, start -> m.saveProgram(draft, start) }, onBack = { m.back() })
            else LaunchedEffect(Unit) { m.back() }
        }
        is Route.TrainingCheckpoint -> {
            val data = load(route, null as Triple<List<os.health.app.data.TrainingExerciseEntity>, Pair<os.health.app.data.TrainingCheckpointEntity, Map<String, os.health.app.data.TrainingMeasureEntity>>, ByteArray?>?) {
                val cp = repo.training.checkpoint(route.programId, route.kind)
                Triple(repo.db.training().exercises(route.programId), cp, repo.training.photo(cp.first.photoSourceId))
            }
            val photoPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) m.pickTrainingPhoto(uri) }
            val picked = m.trainingPhoto
            if (data != null) TrainingCheckpointScreen(route.kind, data.first, data.second.first, data.second.second, picked?.first ?: data.third, picked != null, he,
                onPickPhoto = { photoPicker.launch(arrayOf("image/*")) }, onSave = { c, ms -> m.saveCheckpoint(c, ms) }, onBack = { m.trainingPhoto = null; m.back() })
        }
        is Route.TrainingReview -> {
            val data = load(route, null as Triple<os.health.app.data.TrainingRepo.ProgramView?, os.health.app.data.TrainingRepo.SleepFacts?, Pair<ByteArray?, ByteArray?>>?) {
                val v = repo.training.view(route.programId)
                Triple(v, repo.training.sleepFacts(route.programId), repo.training.photo(v?.start?.photoSourceId) to repo.training.photo(v?.end?.photoSourceId))
            }
            val v = data?.first
            if (v != null) {
                val review = v.program.reviewJson?.let { os.health.core.training.TrainingJson.endReview(it) }
                LaunchedEffect(v.program.id) { if (review == null && m.activeProvider() != null && m.trainingBusy == null) m.endReview(v.program.id) }
                TrainingReviewScreen(v, review, data.second, data.third.first, data.third.second, he, m.trainingBusy == "review", m.activeProvider() != null,
                    onGenerate = { m.endReview(v.program.id) }, onBack = { m.back() })
            }
        }
        Route.Settings -> {
            val ctx = LocalContext.current
            val store = remember { ProviderStore(ctx) }
            val providers = load(route, emptyList<os.health.app.vault.ProviderConfig>()) { store.list() }
            val speechInfo = load(route to "speech", SpeechInfo(null, emptyList())) { SpeechInfo(m.whisper.model, m.latencies()) }
            SettingsScreen(he, m.speech.available() || m.whisper.available(), providers, onLanguage = m::setLanguage, onBackup = onBackup,
                speech = speechInfo, modelProgress = m.modelProgress, onDownloadModel = m::downloadModel, onDeleteModel = m::deleteModel,
                onCheckCode = { repo.vault.checkRecoveryCode(it) },
                onAddProvider = { store.add(it); m.bump() }, onRemoveProvider = { store.remove(it); m.bump() }, onBack = { m.back() })
        }
    }
}

fun reviewItems(repo: Repo): List<ReviewItem> = repo.reviewQueue().map { ReviewItem(it, repo.db.labs().report(it.reportId)) }

fun homeCards(repo: Repo, he: Boolean): Pair<List<HomeCard>, Int> {
    val cards = mutableListOf<HomeCard>()
    val review = repo.reviewQueue()
    if (review.isNotEmpty()) cards += HomeCard("review:" + review.joinToString { it.id + it.revision }.hashCode(), CardKind.SOURCE_WARNING,
        if (review.size == 1) (if (he) "ערך אחד דורש אימות" else "1 value needs checking")
        else (if (he) "יש ${review.size} ערכים שדורשים אימות" else "${review.size} values need checking"), if (he) "לאימות" else "Check", false, Route.ReviewList)
    val confirm = repo.pendingConfirmations()
    if (confirm.isNotEmpty()) cards += HomeCard("confirm:" + confirm.joinToString { it.id }.hashCode(), CardKind.SOURCE_WARNING,
        if (he) "${confirm.size} רישומים מחכים להבהרה" else "${confirm.size} logs need a detail", if (he) "לציר הזמן" else "Open", false, Route.Timeline)
    val today = LocalDate.now(repo.zone)
    repo.db.care().all().forEach { c ->
        val core = repo.toCore(c)
        if (CareSchedule.status(core, today) == CareStatus.DUE) cards += HomeCard("care:${c.id}:${c.revision}:${c.due}", CardKind.DUE,
            if (he) "הגיע מועד: ${c.title}" else "Due: ${c.title}", if (he) "בוצע" else "Done", true, c.id)
    }
    repo.db.labs().allBatches().filter { it.state == "STAGED" }.forEach { b ->
        cards += HomeCard("batch:${b.id}", CardKind.IMPORT, if (he) "ייבוא בדיקות ממתין לאישור" else "A lab import is waiting for your confirmation",
            if (he) "פתיחה" else "Open", false, Route.ImportPreview(b.id))
    }
    repo.training.active()?.let { p ->
        val endCp = repo.db.training().checkpoints(p.id).firstOrNull { it.kind == "END" }
        if (!today.isBefore(LocalDate.parse(p.endDate)) && endCp == null) cards += HomeCard("trainingend:${p.id}", CardKind.DUE,
            if (he) "עברו שלושה חודשים: מדידות סיום לתוכנית האימונים" else "Three months are up: end measurements for your training program",
            if (he) "למדידה" else "Measure", false, Route.TrainingCheckpoint(p.id, "END"))
    }
    val total = review.size + confirm.size + cards.count { it.kind != CardKind.SOURCE_WARNING }
    return cards to total
}

/** Decrypts an original into a short-lived cache file, renders one page, and deletes the file. */
fun renderPage(m: AppModel, repo: Repo, sourceId: String, page: Int): Bitmap? {
    val src = repo.db.labs().source(sourceId) ?: return null
    val bytes = repo.vault.getBlob(src.id, src.blobId ?: return null)
    if (src.mime != "application/pdf") return BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
    val tmp = File(m.getApplication<android.app.Application>().cacheDir, UUID.randomUUID().toString())
    return try {
        tmp.writeBytes(bytes)
        ParcelFileDescriptor.open(tmp, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
            PdfRenderer(fd).use { r ->
                val idx = (page - 1).coerceIn(0, r.pageCount - 1)
                r.openPage(idx).use { p ->
                    val w = 1400; val h = (w.toFloat() * p.height / p.width).toInt()
                    Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { it.eraseColor(AColor.WHITE); p.render(it, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY) }
                }
            }
        }
    } catch (e: Exception) { null } finally { tmp.delete() }
}
