package os.health.app.ui

import android.graphics.BitmapFactory
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import os.health.app.data.TrainingCheckpointEntity
import os.health.app.data.TrainingExerciseEntity
import os.health.app.data.TrainingMeasureEntity
import os.health.app.data.TrainingRepo
import os.health.core.training.ChangeKind
import os.health.core.training.DraftExercise
import os.health.core.training.EndReview
import os.health.core.training.ProgramAnalysis
import os.health.core.training.ProgramDraft
import os.health.core.training.Progression
import java.math.BigDecimal
import java.time.LocalDate

private fun kg(s: String?, he: Boolean) = s?.let { ltr(it) + if (he) " ק״ג" else " kg" }
private fun prescription(e: TrainingExerciseEntity, he: Boolean) =
    listOfNotNull(listOfNotNull(e.sets, e.reps).takeIf { it.isNotEmpty() }?.joinToString(" × ")?.let(::ltr), kg(e.weightKg, he)).joinToString(" · ")

@Composable
private fun Box14(content: @Composable () -> Unit) {
    Surface(color = MaterialTheme.colorScheme.surface, shape = RoundedCornerShape(14.dp), border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) { Column(Modifier.padding(14.dp)) { content() } }
}

@Composable
fun RestTimerBar(endsAt: Long?, onStart: () -> Unit, onCancel: () -> Unit) {
    var now by remember { mutableStateOf(android.os.SystemClock.elapsedRealtime()) }
    LaunchedEffect(endsAt) { while (endsAt != null) { now = android.os.SystemClock.elapsedRealtime(); delay(250) } }
    val left = endsAt?.let { ((it - now) / 1000).coerceAtLeast(0) }
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(ltr(left?.let { "%d:%02d".format(it / 60, it % 60) } ?: "2:00"), style = MaterialTheme.typography.headlineMedium,
            color = if (left != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.weight(1f))
        Button(onClick = onStart) { Text(if (endsAt == null) tr("Rest", "מנוחה") else tr("Restart", "מחדש")) }
        if (endsAt != null) OutlinedButton(onClick = onCancel) { Text(tr("Cancel", "ביטול")) }
    }
}

@Composable
fun PainDialog(exercise: String, onSave: (String, String?, String?) -> Unit, onDismiss: () -> Unit) {
    var severity by remember { mutableStateOf("DISCOMFORT") }
    var location by remember { mutableStateOf<String?>(null) }
    var note by remember { mutableStateOf("") }
    val he = LocalHebrew.current
    val places = listOf("elbow" to "מרפק", "shoulder" to "כתף", "knee" to "ברך", "lower back" to "גב תחתון", "wrist" to "שורש כף יד", "hip" to "ירך", "neck" to "צוואר", "other" to "אחר")
    AlertDialog(onDismissRequest = onDismiss, title = { Text(exercise) },
        text = {
            Column {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("DISCOMFORT" to tr("Discomfort", "אי נוחות"), "PAIN" to tr("Pain", "כאב"), "STOPPED" to tr("Stopped", "הפסקתי")).forEach { (k, l) ->
                        FilterChip(selected = severity == k, onClick = { severity = k }, label = { Text(l) })
                    }
                }
                Gap(6)
                androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    places.forEach { (en, hb) -> FilterChip(selected = location == en, onClick = { location = if (location == en) null else en }, label = { Text(if (he) hb else en) }) }
                }
                OutlinedTextField(note, { note = it.take(300) }, placeholder = { Text(tr("Note (optional, the keyboard mic works)", "הערה (לא חובה, אפשר במיקרופון של המקלדת)")) })
            }
        },
        confirmButton = { TextButton(onClick = { onSave(severity, location, note) }) { Text(tr("Save", "שמירה")) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(tr("Cancel", "ביטול")) } })
}

@Composable
fun TrainingHome(
    view: TrainingRepo.ProgramView?,
    hebrew: Boolean,
    day: String,
    timerEndsAt: Long?,
    busy: String?,
    aiConnected: Boolean,
    startPhoto: ByteArray?,
    endPhoto: ByteArray?,
    onDay: (String) -> Unit,
    onTimerStart: () -> Unit,
    onTimerCancel: () -> Unit,
    onWeight: (String, String?) -> Unit,
    onPain: (String, String, String?, String?) -> Unit,
    onCheckpoint: (String) -> Unit,
    onAnalyze: () -> Unit,
    onReview: () -> Unit,
    onReplace: () -> Unit,
    onBack: () -> Unit,
) {
    var painFor by remember { mutableStateOf<TrainingExerciseEntity?>(null) }
    var weightFor by remember { mutableStateOf<TrainingExerciseEntity?>(null) }
    var showProgress by rememberSaveable { mutableStateOf(false) }
    var showDetails by rememberSaveable { mutableStateOf(false) }
    LazyColumn(Modifier.fillMaxSize()) {
        item { ScreenHeader(tr("Training", "אימונים"), onBack) }
        if (view == null) {
            item {
                Note(tr("Upload your A/B program (photo, PDF or pasted text). Record measurements at the start and after three months; in between, the timer and pain reports are all you need.",
                    "מעלים את תוכנית ה־A/B שלך (צילום, PDF או טקסט). מדידות בהתחלה ואחרי שלושה חודשים, ובאמצע רק טיימר ודיווחי כאב."))
                Button(onClick = onReplace, modifier = Modifier.padding(16.dp)) { Text(tr("Upload a program", "העלאת תוכנית")) }
            }
            return@LazyColumn
        }
        val p = view.program
        item {
            Note(tr("Program ", "תוכנית ") + fmtDate(LocalDate.parse(p.startDate), hebrew) + " – " + fmtDate(LocalDate.parse(p.endDate), hebrew) +
                " · " + tr("week ${minOf(view.week, view.totalWeeks)} of ${view.totalWeeks}", "שבוע ${ltr(minOf(view.week, view.totalWeeks).toString())} מתוך ${ltr(view.totalWeeks.toString())}"))
            if (view.endDue && view.end == null) Note(tr("Three months are up: time for the end measurements.", "עברו שלושה חודשים: הגיע הזמן למדידות הסיום."), warn = true)
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                listOf("A", "B").forEach { d ->
                    FilterChip(selected = day == d, onClick = { onDay(d) }, label = { Text(tr("Workout $d", "אימון $d"), style = MaterialTheme.typography.titleMedium) },
                        modifier = Modifier.weight(1f))
                }
            }
            RestTimerBar(timerEndsAt, onTimerStart, onTimerCancel)
        }
        items(view.exercises.filter { it.day == day }, key = { it.id }) { e ->
            Box14 {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(e.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        Text(prescription(e, hebrew).ifBlank { "—" }, style = MaterialTheme.typography.bodyLarge,
                            modifier = Modifier.clickable { weightFor = e }.padding(vertical = 2.dp))
                        e.notes?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    }
                    TextButton(onClick = { weightFor = e }) { Text(tr("Weight", "משקל")) }
                    TextButton(onClick = { painFor = e }) { Text(tr("Pain", "כאב"), color = MaterialTheme.colorScheme.error) }
                }
            }
        }
        item {
            Section(tr("Measurements", "מדידות"))
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton(onClick = { onCheckpoint("START") }, modifier = Modifier.weight(1f)) { Text(if (view.start == null) tr("Start: record", "התחלה: למדידה") else tr("Start: edit", "התחלה: עריכה")) }
                OutlinedButton(onClick = { onCheckpoint("END") }, modifier = Modifier.weight(1f)) { Text(if (view.end == null) tr("End: record", "סיום: למדידה") else tr("End: edit", "סיום: עריכה")) }
            }
            if (view.end != null) TextButton(onClick = onReview, modifier = Modifier.padding(horizontal = 12.dp)) { Text(tr("End of program summary", "סיכום סוף התוכנית")) }
            RowItem((if (showProgress) "▾ " else "▸ ") + tr("Progress: start against end", "התקדמות: התחלה מול סיום"), null) { showProgress = !showProgress }
        }
        if (showProgress) items(view.rows, key = { "r" + it.e.id }) { r -> ProgressRow(r, hebrew) }
        item {
            Section(tr("Body composition", "הרכב גוף"))
            BodyCompare(view.start, view.end, startPhoto, endPhoto, hebrew)
            Section(tr("Program analysis", "ניתוח התוכנית"))
            val a = p.analysisJson?.let { os.health.core.training.TrainingJson.analysis(it) }
            when {
                busy == "analyze" -> { LinearProgressIndicator(Modifier.fillMaxWidth().padding(16.dp)); Note(tr("Analysing the program…", "מנתח את התוכנית…")) }
                a != null -> {
                    a.top.forEach { i -> Box14 { Text(i.title, fontWeight = FontWeight.SemiBold); Text(i.detail, style = MaterialTheme.typography.bodyMedium) } }
                    if (a.details.isNotEmpty()) TextButton(onClick = { showDetails = !showDetails }, modifier = Modifier.padding(horizontal = 12.dp)) {
                        Text(if (showDetails) tr("Hide details", "הסתרת הפירוט") else tr("Full analysis", "הניתוח המלא"))
                    }
                    if (showDetails) a.details.forEach { d -> Column(Modifier.padding(horizontal = 20.dp, vertical = 6.dp)) {
                        Text(d.title, fontWeight = FontWeight.SemiBold); Text(d.text, style = MaterialTheme.typography.bodyMedium)
                    } }
                    TextButton(onClick = onAnalyze, modifier = Modifier.padding(horizontal = 12.dp)) { Text(tr("Analyse again", "ניתוח מחדש")) }
                }
                aiConnected -> TextButton(onClick = onAnalyze, modifier = Modifier.padding(horizontal = 12.dp)) { Text(tr("Analyse the program", "ניתוח התוכנית")) }
                else -> Note(tr("Connect an AI in the advisor to get an analysis.", "לניתוח צריך לחבר AI ביועץ."))
            }
            if (view.pain.isNotEmpty()) {
                Section(tr("Pain during this program", "כאבים בתוכנית הזו"))
                view.pain.take(10).forEach { pr ->
                    RowItem(pr.exercise, listOfNotNull(pr.at?.toLocalDate()?.let { fmtDate(it, hebrew) }, painLabel(pr.severity, hebrew), pr.location, pr.note).joinToString(" · "),
                        warn = pr.severity != "DISCOMFORT")
                }
            }
            Gap(12)
            OutlinedButton(onClick = onReplace, modifier = Modifier.padding(horizontal = 16.dp)) { Text(tr("Replace program", "החלפת תוכנית")) }
            Gap(24)
        }
    }
    painFor?.let { e -> PainDialog(e.name, onSave = { s, l, n -> onPain(e.name, s, l, n); painFor = null }, onDismiss = { painFor = null }) }
    weightFor?.let { e ->
        var w by remember(e.id) { mutableStateOf(e.weightKg ?: "") }
        AlertDialog(onDismissRequest = { weightFor = null }, title = { Text(e.name) },
            text = {
                Column {
                    Text(tr("New working weight. The date is kept so the summary can show when progress stopped.", "משקל עבודה חדש. התאריך נשמר כדי שהסיכום יראה מתי ההתקדמות נעצרה."),
                        style = MaterialTheme.typography.bodySmall)
                    OutlinedTextField(w, { w = it.filter { c -> c.isDigit() || c == '.' || c == ',' }.take(6) }, suffix = { Text(tr("kg", "ק״ג")) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true)
                }
            },
            confirmButton = { TextButton(onClick = { onWeight(e.id, w.ifBlank { null }); weightFor = null }) { Text(tr("Save", "שמירה")) } },
            dismissButton = { TextButton(onClick = { weightFor = null }) { Text(tr("Cancel", "ביטול")) } })
    }
}

fun painLabel(s: String, he: Boolean) = when (s) { "STOPPED" -> if (he) "הפסקתי בגלל כאב" else "stopped because of pain"; "PAIN" -> if (he) "כאב" else "pain"; else -> if (he) "אי נוחות" else "discomfort" }

private fun measureText(m: TrainingMeasureEntity?, he: Boolean): String = m?.let {
    listOfNotNull(
        it.weightKg?.let { w -> ltr(w) + (if (he) " ק״ג" else " kg") } ?: (if (he) "משקל גוף" else "bodyweight"),
        it.reps?.let { r -> ltr(r.toString()) + (if (he) " חזרות" else " reps") },
        it.rir?.let { r -> ltr("RIR " + if (r >= 4) "4+" else r.toString()) },
    ).joinToString(", ")
} ?: "—"

@Composable
private fun ProgressRow(r: TrainingRepo.ExerciseRow, he: Boolean) {
    val change = when (r.change.kind) {
        ChangeKind.WEIGHT -> r.change.delta!!.let { d -> ltr((if (d.signum() > 0) "+" else "") + d.toPlainString()) } + (if (he) " ק״ג" else " kg")
        ChangeKind.REPS -> r.change.delta!!.let { d -> ltr((if (d.signum() > 0) "+" else "") + d.toPlainString()) } + (if (he) " חזרות" else " reps")
        ChangeKind.SAME -> if (he) "ללא שינוי" else "no change"
        ChangeKind.BOTH_SHOWN -> if (he) "לא ניתן להשוות ישירות" else "not directly comparable"
        ChangeKind.MISSING -> ""
    }
    Box14 {
        Text("${r.e.day} · ${r.e.name}", fontWeight = FontWeight.SemiBold)
        Row(Modifier.fillMaxWidth()) {
            Column(Modifier.weight(1f)) { Text(if (he) "התחלה" else "Start", style = MaterialTheme.typography.labelSmall); Text(measureText(r.start, he)) }
            Column(Modifier.weight(1f)) { Text(if (he) "סיום" else "End", style = MaterialTheme.typography.labelSmall); Text(measureText(r.end, he)) }
            Column(Modifier.weight(1f)) { Text(if (he) "שינוי" else "Change", style = MaterialTheme.typography.labelSmall); Text(change, fontWeight = FontWeight.Medium) }
        }
        if (r.change.effortDiffers) Text(if (he) "המאמץ (RIR) שונה, אז זה לא בהכרח שיפור" else "Effort (RIR) differs, so not necessarily an improvement",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
    }
}

private fun bodyLine(c: TrainingCheckpointEntity?, he: Boolean): List<Pair<String, String>> {
    if (c == null) return emptyList()
    val w = Progression.mean(c.bodyWeights.orEmpty().split(',').mapNotNull { it.trim().toBigDecimalOrNull() })
    return listOfNotNull(
        w?.let { (if (he) "משקל (ממוצע)" else "Weight (avg)") to ltr("$it") + (if (he) " ק״ג" else " kg") },
        c.bodyFatPct?.let { (if (he) "אחוז שומן" else "Body fat") to ltr("$it%") },
        c.muscle?.let { (if (he) "מסת שריר" else "Muscle") to ltr(it + " " + (if (c.muscleUnit == "%") "%" else if (he) "ק״ג" else "kg")) },
        c.waistCm?.let { (if (he) "היקף מותניים" else "Waist") to ltr(it) + (if (he) " ס״מ" else " cm") },
    )
}

@Composable
fun BodyCompare(start: TrainingCheckpointEntity?, end: TrainingCheckpointEntity?, startPhoto: ByteArray?, endPhoto: ByteArray?, he: Boolean) {
    val s = bodyLine(start, he).toMap(); val e = bodyLine(end, he).toMap()
    val keys = (s.keys + e.keys).distinct()
    if (keys.isEmpty() && startPhoto == null && endPhoto == null) { Note(if (he) "עדיין אין מדידות." else "No measurements yet."); return }
    Box14 {
        Row(Modifier.fillMaxWidth()) {
            Spacer(Modifier.weight(1.2f))
            Text(if (he) "התחלה" else "Start", Modifier.weight(1f), style = MaterialTheme.typography.labelMedium)
            Text(if (he) "סיום" else "End", Modifier.weight(1f), style = MaterialTheme.typography.labelMedium)
        }
        keys.forEach { k -> Row(Modifier.fillMaxWidth().padding(vertical = 3.dp)) {
            Text(k, Modifier.weight(1.2f), style = MaterialTheme.typography.bodyMedium)
            Text(s[k] ?: "—", Modifier.weight(1f)); Text(e[k] ?: "—", Modifier.weight(1f))
        } }
        if (startPhoto != null || endPhoto != null) Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(startPhoto, endPhoto).forEach { b ->
                Box(Modifier.weight(1f).aspectRatio(0.75f)) {
                    b?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }?.let { bmp ->
                        Image(bmp.asImageBitmap(), null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                    } ?: Text("—", Modifier.align(Alignment.Center))
                }
            }
        }
    }
}

@Composable
fun TrainingUploadScreen(hebrew: Boolean, busy: Boolean, aiConnected: Boolean, onPickFile: () -> Unit, onText: (String) -> Unit, onBack: () -> Unit) {
    var text by rememberSaveable { mutableStateOf("") }
    LazyColumn(Modifier.fillMaxSize()) {
        item {
            ScreenHeader(tr("Upload a program", "העלאת תוכנית"), onBack)
            Note(if (aiConnected) tr("A photo or PDF is read by the AI you connected; the program itself is not health data. You check every line before saving.",
                "צילום או PDF נקראים על ידי ה־AI שחיברת. התוכנית עצמה אינה מידע רפואי. כל שורה נבדקת על ידך לפני השמירה.")
                else tr("Without a connected AI only pasted text can be read.", "בלי AI מחובר אפשר רק להדביק טקסט."))
            if (aiConnected) Button(onClick = onPickFile, enabled = !busy, modifier = Modifier.padding(16.dp)) { Text(tr("Photo or PDF", "צילום או PDF")) }
            Section(tr("Or paste the program", "או להדביק את התוכנית"))
            OutlinedTextField(text, { text = it.take(8000) }, minLines = 6, placeholder = { Text("אימון A\nסקוואט 3x8 90 ק\"ג\n…\nאימון B\n…") },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp))
            Button(onClick = { onText(text) }, enabled = text.isNotBlank() && !busy, modifier = Modifier.padding(16.dp)) { Text(tr("Read", "קריאה")) }
            if (busy) { LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = 16.dp)); Note(tr("Reading the program…", "קורא את התוכנית…")) }
        }
    }
}

@Composable
fun TrainingEditScreen(draft: ProgramDraft, hebrew: Boolean, onSave: (ProgramDraft, LocalDate) -> Unit, onBack: () -> Unit) {
    val a = remember(draft) { mutableStateListOf<DraftExercise>().apply { addAll(draft.a) } }
    val b = remember(draft) { mutableStateListOf<DraftExercise>().apply { addAll(draft.b) } }
    var start by rememberSaveable { mutableStateOf(LocalDate.now().toString()) }
    val startOk = runCatching { LocalDate.parse(start) }.isSuccess
    LazyColumn(Modifier.fillMaxSize()) {
        item {
            ScreenHeader(tr("Check the program", "בדיקת התוכנית"), onBack)
            Note(tr("Fix anything the reading got wrong. Leave a field empty if it is not in the program.", "לתקן כל מה שנקרא לא נכון. שדה שאין בתוכנית נשאר ריק."))
            OutlinedTextField(start, { start = it.take(10) }, label = { Text(tr("Start date (YYYY-MM-DD)", "תאריך התחלה (YYYY-MM-DD)")) }, singleLine = true,
                isError = !startOk, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp))
            if (startOk) Note(tr("Ends ", "מסתיימת ") + fmtDate(LocalDate.parse(start).plusMonths(3), hebrew))
        }
        listOf("A" to a, "B" to b).forEach { (day, list) ->
            item { Section(tr("Workout $day", "אימון $day")) }
            items(list.size, key = { "$day$it" }) { i ->
                val d = list[i]
                Box14 {
                    OutlinedTextField(d.name, { list[i] = d.copy(name = it) }, label = { Text(tr("Exercise", "תרגיל")) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        OutlinedTextField(d.sets.orEmpty(), { list[i] = d.copy(sets = it) }, label = { Text(tr("Sets", "סטים")) }, singleLine = true, modifier = Modifier.weight(1f))
                        OutlinedTextField(d.reps.orEmpty(), { list[i] = d.copy(reps = it) }, label = { Text(tr("Reps", "חזרות")) }, singleLine = true, modifier = Modifier.weight(1f))
                        OutlinedTextField(d.weightKg.orEmpty(), { list[i] = d.copy(weightKg = it) }, label = { Text(tr("kg", "ק״ג")) }, singleLine = true, modifier = Modifier.weight(1f))
                    }
                    OutlinedTextField(d.notes.orEmpty(), { list[i] = d.copy(notes = it) }, label = { Text(tr("Notes", "הערות")) }, modifier = Modifier.fillMaxWidth())
                    TextButton(onClick = { list.removeAt(i) }) { Text(tr("Remove", "הסרה"), color = MaterialTheme.colorScheme.error) }
                }
            }
            item { TextButton(onClick = { list.add(DraftExercise()) }, modifier = Modifier.padding(horizontal = 12.dp)) { Text(tr("Add an exercise to $day", "הוספת תרגיל ל־$day")) } }
        }
        item {
            Button(onClick = { onSave(ProgramDraft(a.toList(), b.toList()), LocalDate.parse(start)) },
                enabled = startOk && (a + b).any { it.name.isNotBlank() }, modifier = Modifier.padding(16.dp)) { Text(tr("Save program", "שמירת התוכנית")) }
            Gap(24)
        }
    }
}

@Composable
fun TrainingCheckpointScreen(
    kind: String,
    exercises: List<TrainingExerciseEntity>,
    checkpoint: TrainingCheckpointEntity,
    measures: Map<String, TrainingMeasureEntity>,
    photo: ByteArray?,
    pickedPhoto: Boolean,
    hebrew: Boolean,
    onPickPhoto: () -> Unit,
    onSave: (TrainingCheckpointEntity, List<TrainingMeasureEntity>) -> Unit,
    onBack: () -> Unit,
) {
    val rows = remember(checkpoint.id) { mutableStateListOf<TrainingMeasureEntity>().apply {
        addAll(exercises.map { e -> measures[e.id] ?: TrainingMeasureEntity("", "", checkpoint.id, e.id, e.weightKg, null, null) })
    } }
    var date by rememberSaveable { mutableStateOf(checkpoint.date) }
    val weights = remember(checkpoint.id) { mutableStateListOf<String>().apply { addAll((checkpoint.bodyWeights.orEmpty().split(',').map { it.trim() }.filter { it.isNotEmpty() } + List(5) { "" }).take(5)) } }
    var fat by rememberSaveable { mutableStateOf(checkpoint.bodyFatPct.orEmpty()) }
    var muscle by rememberSaveable { mutableStateOf(checkpoint.muscle.orEmpty()) }
    var unit by rememberSaveable { mutableStateOf(checkpoint.muscleUnit ?: "kg") }
    var waist by rememberSaveable { mutableStateOf(checkpoint.waistCm.orEmpty()) }
    val num = { s: String -> s.filter { c -> c.isDigit() || c == '.' || c == ',' }.replace(',', '.').take(6) }
    LazyColumn(Modifier.fillMaxSize()) {
        item {
            ScreenHeader(if (kind == "START") tr("Start measurements", "מדידות התחלה") else tr("End measurements", "מדידות סיום"), onBack)
            Note(tr("Fill in what you have; you can come back and finish later.", "ממלאים מה שיש. אפשר לחזור ולהשלים אחר כך."))
            OutlinedTextField(date, { date = it.take(10) }, label = { Text(tr("Date (YYYY-MM-DD)", "תאריך (YYYY-MM-DD)")) }, singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp))
            Section(tr("Exercises: working weight, reps done, reps in reserve", "תרגילים: משקל עבודה, חזרות שבוצעו, חזרות ברזרבה (RIR)"))
        }
        items(rows.size, key = { "m$it" }) { i ->
            val m = rows[i]; val e = exercises.first { it.id == m.exerciseId }
            Box14 {
                Text("${e.day} · ${e.name}", fontWeight = FontWeight.SemiBold)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedTextField(m.weightKg.orEmpty(), { rows[i] = m.copy(weightKg = num(it).ifBlank { null }) }, label = { Text(tr("kg", "ק״ג")) }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.weight(1f))
                    OutlinedTextField(m.reps?.toString().orEmpty(), { rows[i] = m.copy(reps = it.filter(Char::isDigit).take(3).toIntOrNull()) }, label = { Text(tr("Reps", "חזרות")) },
                        singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.weight(1f))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("RIR", style = MaterialTheme.typography.labelMedium)
                    (0..4).forEach { r -> FilterChip(selected = m.rir == r, onClick = { rows[i] = m.copy(rir = if (m.rir == r) null else r) }, label = { Text(ltr(if (r == 4) "4+" else "$r")) }) }
                }
            }
        }
        item {
            Section(tr("Body composition", "הרכב גוף"))
            Note(tr("Same scale, in the morning, fasted, before training and sauna. Weigh on several mornings; the average is used.",
                "אותו משקל, בבוקר, בצום, לפני אימון וסאונה. שוקלים בכמה בקרים, והממוצע נלקח."))
            Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                (0 until 5).forEach { i -> OutlinedTextField(weights[i], { weights[i] = num(it) }, label = { Text(ltr("${i + 1}")) }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.weight(1f)) }
            }
            Progression.mean(weights.mapNotNull { it.toBigDecimalOrNull() })?.let { Note(tr("Average ", "ממוצע ") + ltr("$it") + tr(" kg", " ק״ג")) }
            val f = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)
            OutlinedTextField(fat, { fat = num(it) }, label = { Text(tr("Body fat %", "אחוז שומן")) }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = f)
            Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedTextField(muscle, { muscle = num(it) }, label = { Text(tr("Muscle mass", "מסת שריר")) }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = Modifier.weight(1f))
                FilterChip(selected = unit == "kg", onClick = { unit = "kg" }, label = { Text(tr("kg", "ק״ג")) })
                FilterChip(selected = unit == "%", onClick = { unit = "%" }, label = { Text("%") })
            }
            OutlinedTextField(waist, { waist = num(it) }, label = { Text(tr("Waist (cm), at the navel, relaxed", "היקף מותניים (ס״מ), בגובה הטבור, בלי לכווץ")) }, singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), modifier = f)
            Section(tr("Progress photo (optional)", "תמונת התקדמות (לא חובה)"))
            Note(tr("Same place, same light, same pose each time. Kept encrypted on the phone and in backups, never sent to an AI.",
                "אותו מקום, אותה תאורה, אותה תנוחה בכל פעם. נשמרת מוצפנת בטלפון ובגיבוי, ולא נשלחת ל־AI."))
            photo?.let { b -> BitmapFactory.decodeByteArray(b, 0, b.size)?.let { bmp ->
                Image(bmp.asImageBitmap(), null, contentScale = ContentScale.Crop, modifier = Modifier.padding(16.dp).width(160.dp).height(213.dp))
            } }
            OutlinedButton(onClick = onPickPhoto, modifier = Modifier.padding(horizontal = 16.dp)) {
                Text(if (photo == null && !pickedPhoto) tr("Choose a photo", "בחירת תמונה") else tr("Replace photo", "החלפת תמונה"))
            }
            if (pickedPhoto) Note(tr("New photo chosen; it is saved with the measurements.", "נבחרה תמונה חדשה. היא תישמר עם המדידות."))
            Button(onClick = {
                onSave(checkpoint.copy(date = runCatching { LocalDate.parse(date).toString() }.getOrDefault(checkpoint.date),
                    bodyWeights = weights.filter { it.toBigDecimalOrNull() != null }.joinToString(",").ifBlank { null },
                    bodyFatPct = fat.ifBlank { null }, muscle = muscle.ifBlank { null }, muscleUnit = unit, waistCm = waist.ifBlank { null }),
                    rows.filter { it.weightKg != null || it.reps != null || it.rir != null })
            }, modifier = Modifier.padding(16.dp)) { Text(tr("Save", "שמירה")) }
            Gap(24)
        }
    }
}

@Composable
fun TrainingReviewScreen(
    view: TrainingRepo.ProgramView,
    review: EndReview?,
    sleep: TrainingRepo.SleepFacts?,
    startPhoto: ByteArray?,
    endPhoto: ByteArray?,
    hebrew: Boolean,
    busy: Boolean,
    aiConnected: Boolean,
    onGenerate: () -> Unit,
    onBack: () -> Unit,
) {
    LazyColumn(Modifier.fillMaxSize()) {
        item {
            ScreenHeader(tr("End of program", "סוף התוכנית"), onBack)
            Note(fmtDate(LocalDate.parse(view.program.startDate), hebrew) + " – " + fmtDate(LocalDate.parse(view.program.endDate), hebrew))
            when {
                review != null -> { Note(review.summary); review.considerations.forEachIndexed { i, c ->
                    Text("${i + 1}. $c", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(horizontal = 20.dp, vertical = 3.dp)) } }
                busy -> LinearProgressIndicator(Modifier.fillMaxWidth().padding(16.dp))
                aiConnected -> TextButton(onClick = onGenerate, modifier = Modifier.padding(horizontal = 12.dp)) { Text(tr("Write the summary", "הפקת סיכום")) }
            }
            val improved = view.rows.filter { (it.change.kind == ChangeKind.WEIGHT || it.change.kind == ChangeKind.REPS) && it.change.delta!!.signum() > 0 }
            val flat = view.rows.filter { it.change.kind == ChangeKind.SAME || ((it.change.kind == ChangeKind.WEIGHT || it.change.kind == ChangeKind.REPS) && it.change.delta!!.signum() <= 0) }
            Section(tr("Improved", "השתפרו") + " · " + ltr(improved.size.toString()))
        }
        items(view.rows.filter { (it.change.kind == ChangeKind.WEIGHT || it.change.kind == ChangeKind.REPS) && it.change.delta!!.signum() > 0 }, key = { "i" + it.e.id }) { ProgressRow(it, hebrew) }
        item {
            val flat = view.rows.filter { it.change.kind == ChangeKind.SAME || ((it.change.kind == ChangeKind.WEIGHT || it.change.kind == ChangeKind.REPS) && it.change.delta!!.signum() <= 0) }
            if (flat.isNotEmpty()) {
                Section(tr("No observed improvement", "ללא שיפור נראה"))
                flat.forEach { r -> RowItem("${r.e.day} · ${r.e.name}", listOfNotNull(tr("Start: ", "התחלה: ") + measureText(r.start, hebrew), tr("End: ", "סיום: ") + measureText(r.end, hebrew),
                    r.lastIncrease?.let { d -> tr("weight last raised in week ", "המשקל עלה לאחרונה בשבוע ") + ltr(Progression.week(LocalDate.parse(view.program.startDate), d).toString()) }
                        ?: tr("weight never raised", "המשקל לא עלה")).joinToString(" · ")) }
            }
            val other = view.rows.filter { it.change.kind == ChangeKind.BOTH_SHOWN || it.change.kind == ChangeKind.MISSING }
            if (other.isNotEmpty()) {
                Section(tr("Not directly comparable or missing", "לא ניתן להשוות או חסר"))
                other.forEach { r -> RowItem("${r.e.day} · ${r.e.name}", tr("Start: ", "התחלה: ") + measureText(r.start, hebrew) + " · " + tr("End: ", "סיום: ") + measureText(r.end, hebrew)) }
            }
            Section(tr("Body composition", "הרכב גוף"))
            BodyCompare(view.start, view.end, startPhoto, endPhoto, hebrew)
            Section(tr("Pain and injuries", "כאבים ופציעות"))
            if (view.pain.isEmpty()) Note(tr("No pain reported during the program.", "לא דווחו כאבים בתוכנית."))
            view.pain.forEach { pr -> RowItem(pr.exercise, listOfNotNull(pr.at?.toLocalDate()?.let { fmtDate(it, hebrew) }, painLabel(pr.severity, hebrew), pr.location, pr.note).joinToString(" · "),
                warn = pr.severity != "DISCOMFORT") }
            sleep?.let { s ->
                Section(tr("Sleep and recovery (watch)", "שינה והתאוששות (שעון)"))
                fun f(d: Double?, dec: Int) = d?.let { "%.${dec}f".format(it) } ?: "—"
                KeyValue(tr("Nights with data", "לילות עם נתונים"), ltr("${s.nights} / ${s.beforeNights}"))
                KeyValue(tr("Sleep, hours (program / 90 days before)", "שינה בשעות (בתוכנית / 90 יום לפני)"), ltr("${f(s.sleepH, 1)} / ${f(s.beforeSleepH, 1)}"))
                KeyValue(tr("HRV, ms", "HRV, מילישניות"), ltr("${f(s.hrv, 0)} / ${f(s.beforeHrv, 0)}"))
                KeyValue(tr("Resting heart rate", "דופק מנוחה"), ltr("${f(s.rhr, 0)} / ${f(s.beforeRhr, 0)}"))
            }
            Gap(24)
        }
    }
}
